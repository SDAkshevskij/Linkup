# LinkUp E2EE v1 — draft wire contract (S1)

**Status:** Android and Linux implement local native authenticated record framing and atomic inbox staging in the Agent draft branch. Cloud distribution and execution remain disabled. Verified enrollment and rotation, OS-protected key storage, authenticated dispatch, encrypted file transport and provider cutover remain release gates. [Framing source PR](https://github.com/SDAkshevskij/Linkup/pull/6)

## Threat model and boundary

The server, disk providers and network observers may read, modify, reorder, duplicate, delay or drop traffic. Trusted devices must verify records locally using keys from a separately verified owner-signed roster, never keys supplied by a record or cloud response. A compromised trusted endpoint can read its own data; revocation cannot erase previously learned keys or content. An offline device cannot detect a withheld new roster; it must queue uploads until its current trust state can be checked. Server availability and traffic metadata such as opaque IDs, ciphertext size and operational timing are not protected. HTTPS/WSS with certificate validation remains mandatory in addition to E2EE. Local history remains plaintext under OS access controls; keys and authentication tokens belong in protected OS storage.

## Canonical record framing

All fields are raw binary. The header is exactly 81 bytes:

| Offset | Bytes | Field |
|---:|---:|---|
| 0 | 1 | Version, exactly 1 |
| 1 | 16 | Account UUID in RFC network byte order |
| 17 | 16 | Record UUID in RFC network byte order |
| 33 | 16 | Sender device UUID in RFC network byte order |
| 49 | 8 | Epoch, unsigned big-endian, accepted range 1..2^63-1 |
| 57 | 24 | Fresh random nonce from libsodium randombytes_buf |

Nil UUIDs are invalid. No UUID version/variant restriction is imposed beyond nonzero. Header is the exact AEAD AAD. Account and epoch must match trusted receiver state; sender ID must map to an independently trusted, epoch-authorized Ed25519 key. Version, identifiers, lengths and epoch are checked before cryptography.

The framing API intentionally distinguishes construction from parsing:
- **assemble** accepts exactly one Header, ciphertext including its 16-byte AEAD tag, and exactly one 64-byte detached signature and returns header || ciphertext || signature.
- **split_untrusted / splitUntrusted** performs structural validation only. Returned values are explicitly untrusted and must never reach application state before trust, signature and AEAD verification.
- **signature_input / signatureInput** returns ASCII("LinkUp/record/v1") || 0x00 || header || ciphertext.

No alternate wire builder, plaintext fallback or permissive parser is part of v1.

## Cryptographic operations

Derive the 32-byte record key with libsodium crypto_kdf_derive_from_key, subkey ID 1, context LUrecord, from the current 32-byte account epoch key. File-key wrapping uses the separate 8-byte context LUfilekw, also ID 1.

Encrypt record plaintext with crypto_aead_xchacha20poly1305_ietf_encrypt using the header as AAD, a fresh 24-byte random nonce and the derived record key. Sensitive type, timestamps, names, contents and metadata live inside ciphertext. Sign the domain-separated signature input with detached Ed25519. The receiver verifies trust and detached signature before AEAD decryption and releases neither plaintext nor side effects on any failure.

Record plaintext is capped at 1 MiB in v1, excluding the 16-byte tag. Envelope length is therefore 161..1,048,737 bytes. Oversize records stay local pending the file/segmentation path; they are never truncated or downgraded. File payloads use the separate secretstream design in TASKS.md and are not implemented here.

## Receiver/lifecycle gates still required

Android `SecureRecords.stage` and Linux `stage_record` deduplicate account and record UUID together with insertion of authenticated plaintext into an app-private SQLite inbox. They save the highest accepted epoch and reject a conflicting ciphertext or a lower epoch. The application effect still needs a transaction with the durable dispatch receipt before remote commands become usable. Trust snapshots must come from the verified roster, with S2 responsible for durable membership and key rotation.

Enrollment must bind account, both device identities and roles, both X25519/Ed25519 public keys and an expiring one-time challenge into at least a 128-bit out-of-band transcript fingerprint and proof of possession. Owner signature covers recipient/account/epoch/challenge-bound sealed-key envelope. Verify before unsealing. Only the owner-authorized writer changes membership. Revocation rotates to a fresh epoch key for remaining devices. This is stored-history encryption, not a forward-secret ratchet.

## Verification and upstream reuse

| Component | Decision | Evidence / source | License / status |
|---|---|---|---|
| Wire framing | Build small native codecs | Python struct/UUID and Java ByteBuffer/UUID only | Project code; no upstream source copied |
| KDF/AEAD/signature primitives | Adopt libsodium APIs mandated by TASKS.md | Official docs plus libsodium revision 8524e1f3129409416e66cb27c921d44fb70b4c87 | ISC; runtime pin/binding still pending |
| KDF oracle | Reuse expected test output | test/default/kdf.c and kdf.exp at pinned revision | ISC test-vector data |
| XChaCha oracle | Reuse expected test output | test/default/aead_xchacha20poly1305.c and .exp at pinned revision | ISC test-vector data |
| Ed25519 oracle | Reuse RFC 8032 vector 1 | RFC 8032 | Standard test vector |
| Linux runtime binding | PyNaCl AEAD, nonce and Ed25519 plus the system libsodium `crypto_kdf` ABI | Linux fixture used PyNaCl 1.5.0 and libsodium 1.0.18 | Native API tests pass locally. Use supported distro package updates. App deployment and protected key storage remain open. |
| Android runtime binding | LazySodium Android 5.2.0 with libsodium 1.0.20 and JNA 5.17.0 | [Release and sources](https://github.com/terl/lazysodium-android/releases/tag/v5.2.0) | API 36 x86_64 verifies decrypting the shared vector, sealing and opening an empty record, wrong key and signature rejection, and persistent replay. Android ARM hardware awaits verification. |

The synthetic LinkUp fixture is checked only after the loaded libsodium passes external KDF/XChaCha known-answer vectors and RFC 8032 Ed25519. The fixture then checks LinkUp domain separation, AAD, detached signatures, wrong key/signature rejection and tamper rejection. This does not constitute an external audit of the assembled protocol.

The original framing review remains in PR #6. In the Agent branch, protection against duplicate delivery and clock-free monotonic epoch checks are exercised before any network transport. [Framing review](https://github.com/SDAkshevskij/Linkup/blob/49ba1c99f25fe7b206f72f96b7149af5227dc2cd/DIFFERENTIAL_REVIEW_REPORT.md)

TDD ran the Android instrumentation compilation before `SecureRecords` existed and reproduced the missing adapter. The test APK packages the same `secure_wire_v1.properties` used by the Linux oracle. The Android emulator invocation `adb shell am instrument -w -e class io.linkup.app.security.SecureRecordsTest io.linkup.app.test/androidx.test.runner.AndroidJUnitRunner` returned `OK (1 test)`. `zipalign -c -P 16 4` passed on the debug APK. `readelf -lW` showed 16 KiB-aligned load segments for both native libraries on AArch64 and x86_64.

CI for `039930e` reproduced bytecode version 65 in the official LazySodium AAR against JDK 17's maximum version 61. The Android and release workflows use JDK 21. The Android application and both Kotlin modules target JVM 21 during compilation. D8 produces Android DEX for the existing minSdk 29. [Build failure](https://github.com/SDAkshevskij/Linkup/actions/runs/47569040930)
