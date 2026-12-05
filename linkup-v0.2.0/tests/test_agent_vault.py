from pathlib import Path
import os
import subprocess
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'linux'))


@unittest.skipUnless(os.environ.get('LINKUP_TEST_SECRET_SERVICE') == '1', 'requires an isolated Secret Service')
class AgentVaultTest(unittest.TestCase):
    def test_reads_updates_and_removes_only_the_selected_scope(self):
        from agent_vault import AgentVault
        first = AgentVault('fixture-registration-a')
        second = AgentVault('fixture-registration-b')
        try:
            self.assertIsNone(first.read())
            first.replace({'refresh': 'fixture-first', 'expires': 42})
            second.replace({'refresh': 'fixture-second', 'expires': 43})
            self.assertEqual({'refresh': 'fixture-first', 'expires': 42}, AgentVault('fixture-registration-a').read())
            first.replace({'refresh': 'fixture-rotated', 'expires': 44})
            self.assertEqual('fixture-rotated', first.read()['refresh'])
            first.clear()
            self.assertIsNone(first.read())
            self.assertEqual('fixture-second', second.read()['refresh'])
        finally:
            first.clear()
            second.clear()

    def test_rejects_an_invalid_scope_before_lookup(self):
        from agent_vault import AgentVault
        with self.assertRaises(ValueError):
            AgentVault('')
        with self.assertRaises(ValueError):
            AgentVault('https://unrelated.example/profile')

    def test_unavailable_service_fails_closed(self):
        environment = dict(os.environ, DBUS_SESSION_BUS_ADDRESS='unix:path=/proc/linkup-missing-secret-service')
        source = '''
from agent_vault import AgentVault, VaultUnavailable
try:
    AgentVault('fixture-unavailable').replace({'refresh': 'synthetic-only'})
except VaultUnavailable:
    pass
else:
    raise SystemExit('write unexpectedly succeeded without Secret Service')
'''
        completed = subprocess.run([sys.executable, '-c', source], cwd=Path(__file__).resolve().parents[1] / 'linux',
                                   env=environment, timeout=5, capture_output=True, check=False)
        self.assertEqual(0, completed.returncode, completed.stderr.decode())
