# social-api authentication

The sequence and traveled path of the JWT access token and refresh tokens.

## Token life-cycle and traveled path

### Access JWT (stateless, memory-only)

```
AuthController.login --JwtEncoder(RSA-priv)--> {accessToken: header.payload.sig, expiresAt}
  claims: iss=social-api, sub=userId, email, scope=ROLE_USER, iat, exp=+10m, jti
  --200 JSON body (Cache-Control: no-store)--> browser JS memory (never localStorage, never cookie)
  --Authorization: Bearer <jwt> on every protected call--> JwtAuthenticationFilter
  -> JwtDecoder(RSA-pub, derived at startup from the one configured private key)
  -> signature? exp? iss? -> JwtAuthenticationToken -> @AuthenticationPrincipal Jwt
  -> MeController -> SecurityConfiguration.authenticatedUser(jwt) -> AuthenticatedUser(userId, email)
  exp passed -> 401 -> client calls /refresh (no user interaction)
```

### Refresh opaque (stateful, cookie-only)

```
login/refresh --SecureRandom(32B)--> raw token "rt1_<base64url>"
  --SHA-256--> token_hash --INSERT auth_refresh_session(user_id,hash,expires_at=+30d)--> DB
  raw --Set-Cookie: refresh_token=<raw>; HttpOnly; Secure; SameSite=Lax; Path=/api/auth--> cookie jar
  --Cookie auto-sent to POST /api/auth/refresh, /logout-->
    lookup by hash -> revoked? expired? -> 401
    valid -> INSERT replacement + UPDATE old SET revoked_at=now, rotated_to=new (one transaction)
          -> 200 {new accessToken} + Set-Cookie(new raw)
  reuse of old raw (rotated/consumed) -> REVOKE ALL rows for user + 401 (theft containment)
  logout -> revoke row + Set-Cookie(cleared, Max-Age=0)
```

Key property: stealing access costs <= 10 min; stealing refresh is one-shot and detectable;
a DB leak alone yields only hashes (unusable without inverting SHA-256 on 256-bit randoms).

## Key storage

One RSA-2048 keypair. Only the private key is configured (`social.auth.jwt-private-key`
inline or `social.auth.jwt-private-key-path`); the public key is derived at startup
(`JwtKeysConfiguration`). No JWKS HTTP, no key store. Rotation is a redeploy. Tests generate an
ephemeral key per JVM (`TestJwtKeys` -> `@DynamicPropertySource`) and exercise the production
key path unchanged.

## Why not `User`

`org.springframework.security.core.userdetails.User` is a login-only holder. We use
`SocialUserDetails(userId, email, passwordHash)` at login (discarded afterwards) and
`AuthenticatedUser(userId, email)` per request (from the verified JWT, no DB lookup).

## Registration and verification

Registration is two-stage. `POST /api/auth/register` validates and normalizes the input, writes a
`pending_registration` row holding the profile data, password hash, and SHA-256 verification-token
hash, then hands the raw token to `EmailVerificationSender` (the development
`LoggingEmailVerificationSender` logs only the recipient, never the raw token; an SMTP adapter can replace it without touching the use
case). No `social_user` or `user_profile` row exists yet, so login before verification is 401
unknown/bad credentials. `POST /api/auth/verify-email` locks the pending row by token hash, rejects
unknown or expired tokens with 401, rechecks live email/handle conflicts, creates the verified
`social_user` plus its `user_profile`, and consumes the pending row in one transaction. Duplicate
email or handle against an existing account/profile or an active pending registration is 400; an
expired pending row is replaced by a fresh registration.

## Endpoints

- `POST /api/auth/register` -> 201 (email+password+handle+username+bio; creates the pending registration and sends the verification email; duplicate email or handle 400; no account/profile yet)
- `POST /api/auth/verify-email` -> 204 (consumes the pending registration, creates the verified account and public profile; unknown/expired/consumed 401)
- `POST /api/auth/login` -> 200 `{accessToken, expiresAt}` + refresh cookie (unknown email or wrong password 401)
- `POST /api/auth/refresh` -> 200 new pair (reused/consumed chain 401, missing cookie 401)
- `POST /api/auth/logout` -> 204 + cleared cookie
- `GET /api/auth/me` -> 200 `{id, email}` (Bearer; the protected-resource proof)
- `GET /api/oauth/google/start|callback` -> 501 stubs (`oauth_account` table already exists)

## Deferred (explicitly out)

media-api wiring, gateway, Google round-trip, SMTP (the `EmailVerificationSender` placeholder logs
only the recipient), auth endpoint rate limiting, session/JWKS stores, Caffeine user cache. None
change the token contract above.
