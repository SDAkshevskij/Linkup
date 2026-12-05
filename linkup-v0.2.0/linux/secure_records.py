"""Authenticated v1 records for the native Linux agent. This boundary has no network routes."""

import ctypes
from ctypes.util import find_library
from dataclasses import dataclass
from functools import lru_cache
from hashlib import sha256
from collections.abc import Mapping
from types import MappingProxyType
from uuid import UUID

from nacl.bindings import (
    crypto_aead_xchacha20poly1305_ietf_decrypt,
    crypto_aead_xchacha20poly1305_ietf_encrypt,
    randombytes,
)
from nacl.exceptions import CryptoError
from nacl.signing import SigningKey, VerifyKey

from secure_wire import Header, MAX_PLAINTEXT, NONCE_SIZE, WireError, assemble, signature_input, split_untrusted


class RecordError(ValueError):
    """The record was rejected before application state could change."""


def _key(value: bytes) -> bytes:
    if type(value) is not bytes or len(value) != 32:
        raise RecordError('invalid key')
    return value


@dataclass(frozen=True)
class ReceiveEpoch:
    """A snapshot from verified membership. Envelope senders cannot provide any of these keys."""

    account: UUID
    epoch: int
    key: bytes
    trusted: Mapping[UUID, bytes]

    def __post_init__(self):
        if type(self.account) is not UUID or self.account.int == 0 or type(self.epoch) is not int or not 1 <= self.epoch < 2**63:
            raise RecordError('invalid epoch')
        _key(self.key)
        peers = dict(self.trusted)
        for sender, public_key in peers.items():
            if type(sender) is not UUID or sender.int == 0:
                raise RecordError('invalid trusted sender')
            _key(public_key)
        object.__setattr__(self, 'trusted', MappingProxyType(peers))


@lru_cache(maxsize=1)
def _sodium_kdf():
    # PyNaCl exposes the AEAD, nonce and Ed25519 APIs. Use the system ABI only for crypto_kdf.
    library = find_library('sodium')
    if library is None:
        raise RuntimeError('system libsodium is unavailable')
    sodium = ctypes.CDLL(library)
    sodium.sodium_init.argtypes = []
    sodium.sodium_init.restype = ctypes.c_int
    if sodium.sodium_init() < 0:
        raise RuntimeError('libsodium initialization failed')
    derive = sodium.crypto_kdf_derive_from_key
    derive.argtypes = [ctypes.c_void_p, ctypes.c_size_t, ctypes.c_uint64, ctypes.c_char_p, ctypes.c_char_p]
    derive.restype = ctypes.c_int
    return derive


def _record_key(epoch_key: bytes) -> bytes:
    output = ctypes.create_string_buffer(32)
    try:
        if _sodium_kdf()(output, 32, 1, b'LUrecord', _key(epoch_key)) != 0:
            raise RuntimeError('libsodium key derivation failed')
        return output.raw
    finally:
        ctypes.memset(output, 0, len(output))


def seal_record(account: UUID, record: UUID, sender: UUID, epoch: int, epoch_key: bytes,
                signing_key: SigningKey, plaintext: bytes) -> bytes:
    if type(plaintext) is not bytes or len(plaintext) > MAX_PLAINTEXT:
        raise RecordError('invalid plaintext size or type')
    header = Header(account, record, sender, epoch, randombytes(NONCE_SIZE))
    ciphertext = crypto_aead_xchacha20poly1305_ietf_encrypt(plaintext, header.encode(), header.nonce, _record_key(epoch_key))
    signature = signing_key.sign(signature_input(header, ciphertext)).signature
    return assemble(header, ciphertext, signature)


def open_record(wire: bytes, trusted: ReceiveEpoch) -> tuple[Header, bytes]:
    try:
        header, ciphertext, signature = split_untrusted(wire)
        if header.account != trusted.account or header.epoch != trusted.epoch:
            raise RecordError('record is outside the trusted epoch')
        sender_key = trusted.trusted.get(header.sender)
        if sender_key is None:
            raise RecordError('sender is not trusted')
        VerifyKey(sender_key).verify(signature_input(header, ciphertext), signature)
        return header, crypto_aead_xchacha20poly1305_ietf_decrypt(
            ciphertext, header.encode(), header.nonce, _record_key(trusted.key))
    except (WireError, CryptoError) as rejected:
        raise RecordError('record authentication failed') from rejected


def stage_record(database, wire: bytes, trusted: ReceiveEpoch) -> bool:
    """Commit authenticated input and replay state together to an app-private SQLite inbox."""
    header, plaintext = open_record(wire, trusted)
    if database.in_transaction:
        raise RuntimeError('secure inbox requires its own transaction')
    account, record = header.account.bytes, header.record.bytes
    fingerprint = sha256(wire).digest()
    database.execute('BEGIN IMMEDIATE')
    try:
        database.execute('''CREATE TABLE IF NOT EXISTS secure_epochs (
            account BLOB PRIMARY KEY NOT NULL, epoch INTEGER NOT NULL)''')
        database.execute('''CREATE TABLE IF NOT EXISTS secure_inbox (
            account BLOB NOT NULL, record BLOB NOT NULL, epoch INTEGER NOT NULL,
            sender BLOB NOT NULL, fingerprint BLOB NOT NULL, plaintext BLOB NOT NULL,
            PRIMARY KEY (account, record))''')
        known = database.execute('SELECT epoch FROM secure_epochs WHERE account=?', (account,)).fetchone()
        if known is not None and header.epoch < known[0]:
            raise RecordError('record epoch is stale')
        existing = database.execute('SELECT fingerprint FROM secure_inbox WHERE account=? AND record=?', (account, record)).fetchone()
        if existing is not None:
            if existing[0] != fingerprint:
                raise RecordError('record identifier was reused')
            database.execute('COMMIT')
            return False
        database.execute('INSERT INTO secure_inbox VALUES (?, ?, ?, ?, ?, ?)',
                         (account, record, header.epoch, header.sender.bytes, fingerprint, plaintext))
        database.execute('''INSERT INTO secure_epochs VALUES (?, ?)
            ON CONFLICT(account) DO UPDATE SET epoch=excluded.epoch''', (account, header.epoch))
        database.execute('COMMIT')
    except BaseException:
        if database.in_transaction:
            database.execute('ROLLBACK')
        raise
    return True
