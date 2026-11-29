# Security policy

## Supported version

Security fixes are prepared against the latest source on the repository's default branch. Older APKs should be treated as unsupported unless a release note says otherwise.

## Reporting a vulnerability

Please do not publish exploitable details, personal data, signing keys, access tokens or private device logs in a public issue. Use GitHub's private vulnerability reporting for this repository when it is enabled. If private reporting is unavailable, contact the maintainer through a private channel listed in the repository profile before disclosing details publicly.

## Secrets and release signing

- Never commit `.p12`, `.jks`, `.keystore`, passwords, access tokens, `local.properties`, or private signing material.
- Release signing must use CI secrets and a locally held keystore. The keystore itself must never be uploaded as a repository file or build artifact.
- Treat any signing key that has ever been committed or shared in an archive as compromised. Rotate it before producing trusted releases.
- Review device logs and screen captures for account names, notifications, serials, build fingerprints and other identifying data before publication.
