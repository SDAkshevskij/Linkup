"""One Secret Service item per Linux Agent registration, accessed by the native process."""

import json
import re


class VaultUnavailable(RuntimeError):
    """The protected credential store rejected the operation."""


class AgentVault:
    _profile = re.compile(r'[a-zA-Z0-9._~-]{1,256}\Z')
    _max_bytes = 1024 * 1024

    def __init__(self, registration: str):
        if type(registration) is not str or self._profile.fullmatch(registration) is None:
            raise ValueError('invalid registration')
        try:
            import gi
            gi.require_version('Secret', '1')
            from gi.repository import GLib, Secret
        except (ImportError, ValueError) as unavailable:
            raise VaultUnavailable('Linux Secret Service is unavailable') from unavailable
        self._secret = Secret
        self._failure = GLib.Error
        self._schema = Secret.Schema.new('io.linkup.agent.credentials.v1', Secret.SchemaFlags.NONE,
                                         {'registration': Secret.SchemaAttributeType.STRING})
        self._attributes = {'registration': registration}

    def read(self) -> dict | None:
        try:
            blob = self._secret.password_lookup_sync(self._schema, self._attributes, None)
            if blob is None:
                return None
            if len(blob.encode('utf-8')) > self._max_bytes:
                raise VaultUnavailable('invalid protected credential bundle')
            document = json.loads(blob)
        except (self._failure, ValueError) as unavailable:
            raise VaultUnavailable('could not read Linux Secret Service') from unavailable
        if not isinstance(document, dict):
            raise VaultUnavailable('invalid protected credential bundle')
        return document

    def replace(self, bundle: dict) -> None:
        if type(bundle) is not dict:
            raise ValueError('invalid credential bundle')
        blob = json.dumps(bundle, ensure_ascii=False, allow_nan=False, separators=(',', ':'))
        if len(blob.encode('utf-8')) > self._max_bytes:
            raise ValueError('credential bundle exceeds its limit')
        try:
            stored = self._secret.password_store_sync(self._schema, self._attributes,
                                                      self._secret.COLLECTION_DEFAULT, 'LinkUp Agent', blob, None)
        except self._failure as unavailable:
            raise VaultUnavailable('could not save to Linux Secret Service') from unavailable
        if not stored:
            raise VaultUnavailable('could not save to Linux Secret Service')

    def clear(self) -> None:
        try:
            self._secret.password_clear_sync(self._schema, self._attributes, None)
        except self._failure as unavailable:
            raise VaultUnavailable('could not clear Linux Secret Service') from unavailable
