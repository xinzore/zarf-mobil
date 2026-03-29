This folder is for local OAuth HTTPS callback certificates.

Do not commit private keys or certificates.

Example self-signed cert generation:

```bash
openssl req -x509 -newkey rsa:2048 -nodes \
  -keyout main/ssl/oauth.key \
  -out main/ssl/oauth.crt \
  -days 365 \
  -subj "/CN=127.0.0.1"
```

When needed, point the app to these paths:

- `OAUTH_HTTPS_KEY_PATH`
- `OAUTH_HTTPS_CERT_PATH`
