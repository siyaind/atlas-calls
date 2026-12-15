# Installation data

The Android installation ID in the private X-Atlas-Device header controls access to this installation's server data. Treat it as a credential. Both operations require a POST and return private JSON. They work without connecting a wallet.

- `/installation/export` accepts `{}`. The export includes saved wallet addresses, holdings and observations, alerts, watchlist items, notification history and preferences, saved orders and device-owned financial records. It can contain sensitive financial information. Session and push tokens, installation IDs, private keys, pending transaction data and signatures are excluded.
- `/installation/erase` requires `{"confirm":"ERASE"}`. It deletes these records, push registration, device sessions, pending challenges and device review links. This operation cannot reverse an on-chain transaction or recall a message already delivered to the phone. It also removes local tracking of pending orders. Check pending transactions before erasure.

Signed calls, wallet-owned financial data, community memberships and other wallet-owned records remain with the wallet. The server operation does not remove exported files, Android preferences or widgets. Stop background jobs and reset local installation data after a successful response. Records in provider backups are subject to the provider's retention period.

On a storage conflict the erase request is rejected. No external transaction, authentication operation, signature or erase operation is automatically replayed.
