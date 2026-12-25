# Test Signing Keystore

`utap-test.jks` is a **public, test-only** signing key committed intentionally so that GitHub Actions builds are consistently signed across runs (allowing in-place Android upgrades without uninstalling).

- **Alias**: `utap-test`
- **Store / key password**: `utap-test-only`
- **SHA-256**: `85:0F:21:31:D0:96:68:B5:FA:E0:E8:DA:2D:EB:9E:32:83:AE:72:16:95:35:4C:36:CE:F9:49:D7:72:A7:EF:8E`
- **Valid until**: 2054-05-12

> Never use this keystore for production or public store releases. To override it with a private release key in GitHub Actions, set the `UTAP_KEYSTORE_BASE64`, `UTAP_KEYSTORE_PASSWORD`, `UTAP_KEY_ALIAS`, and `UTAP_KEY_PASSWORD` repository secrets.
