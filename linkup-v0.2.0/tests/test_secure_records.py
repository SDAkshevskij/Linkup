from concurrent.futures import ThreadPoolExecutor
from contextlib import closing
from pathlib import Path
import sqlite3
import sys
import tempfile
from threading import Barrier
import unittest
from uuid import uuid4

from nacl.signing import SigningKey

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'linux'))
from secure_records import ReceiveEpoch, RecordError, open_record, seal_record, stage_record
from secure_wire import NONCE_SIZE, split_untrusted


class SecureRecordsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        path = ROOT / 'tests' / 'secure_wire_v1.properties'
        cls.vector = {key: bytes.fromhex(value) for line in path.read_text().splitlines() if not line.startswith('#')
                      for key, value in [line.split('=', 1)]}
        cls.header, _, _ = split_untrusted(cls.vector['wire'])

    def epoch(self, **changed):
        options = dict(account=self.header.account, epoch=self.header.epoch, key=self.vector['master'],
                       trusted={self.header.sender: self.vector['signing_public']})
        options.update(changed)
        return ReceiveEpoch(**options)

    def test_pinned_vector_and_random_nonce_round_trip(self):
        vector = self.vector
        header, plaintext = open_record(vector['wire'], self.epoch())
        self.assertEqual(self.header, header)
        self.assertEqual(vector['plaintext'], plaintext)
        signing = SigningKey(vector['signing_seed'])
        wires = [seal_record(header.account, uuid4(), header.sender, header.epoch,
                             vector['master'], signing, vector['plaintext']) for _ in range(32)]
        nonces = {open_record(wire, self.epoch())[0].nonce for wire in wires}
        self.assertEqual(32, len(nonces))
        self.assertTrue(all(len(nonce) == NONCE_SIZE for nonce in nonces))
        self.assertTrue(all(open_record(wire, self.epoch())[1] == plaintext for wire in wires))

    def test_wrong_trust_key_and_tampering_release_no_data(self):
        wire = self.vector['wire']
        for epoch in [self.epoch(account=uuid4()), self.epoch(epoch=self.header.epoch + 1), self.epoch(trusted={}),
                      self.epoch(key=b'\x11' * 32), self.epoch(trusted={self.header.sender: bytes(SigningKey.generate().verify_key)})]:
            with self.assertRaises(RecordError):
                open_record(wire, epoch)
        for index in (0, 3, 25, 40, 55, 62, 90, len(wire) - 1):
            tampered = bytearray(wire)
            tampered[index] ^= 1
            with self.assertRaises(RecordError):
                open_record(bytes(tampered), self.epoch())

    def test_replay_survives_restart_and_altered_record_id_is_rejected(self):
        with tempfile.TemporaryDirectory() as work:
            path = str(Path(work) / 'inbox.db')
            wire = self.vector['wire']
            with closing(sqlite3.connect(path)) as database:
                self.assertTrue(stage_record(database, wire, self.epoch()))
            with closing(sqlite3.connect(path)) as database:
                self.assertFalse(stage_record(database, wire, self.epoch()))
                equivocation = seal_record(self.header.account, self.header.record, self.header.sender, self.header.epoch,
                                           self.vector['master'], SigningKey(self.vector['signing_seed']), b'Other content')
                with self.assertRaises(RecordError):
                    stage_record(database, equivocation, self.epoch())
                next_epoch = self.header.epoch + 1
                new_record = seal_record(self.header.account, uuid4(), self.header.sender, next_epoch,
                                         self.vector['master'], SigningKey(self.vector['signing_seed']), b'Next epoch')
                self.assertTrue(stage_record(database, new_record, self.epoch(epoch=next_epoch)))
                with self.assertRaisesRegex(RecordError, 'stale'):
                    stage_record(database, wire, self.epoch())
                self.assertFalse(database.in_transaction)

    def test_only_one_concurrent_delivery_commits(self):
        start = Barrier(2)
        with tempfile.TemporaryDirectory() as work:
            path = str(Path(work) / 'inbox.db')
            wire, epoch = self.vector['wire'], self.epoch()

            def receive():
                with closing(sqlite3.connect(path)) as database:
                    start.wait(timeout=3)
                    return stage_record(database, wire, epoch)

            with ThreadPoolExecutor(max_workers=2) as pool:
                first, second = pool.submit(receive), pool.submit(receive)
                self.assertEqual([False, True], sorted((first.result(timeout=5), second.result(timeout=5))))
            with closing(sqlite3.connect(path)) as database:
                self.assertEqual(1, database.execute('SELECT count(*) FROM secure_inbox').fetchone()[0])


if __name__ == '__main__':
    unittest.main()
