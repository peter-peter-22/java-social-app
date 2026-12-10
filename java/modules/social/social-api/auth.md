# social-api authentication

Auth-only slice of the social service. Full token design: the plan in the chat history
(JWT-access + rotating refresh); this file records the traveled path for the implemented part.
TODO this is a reference to the plan that is in progress, remove after the key rotation is implemented.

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

## Endpoints

- `POST /api/auth/register` -> 201 (email+password+handle+username+bio; duplicate email or handle 400; mints verification token, SMTP deferred: logged)
- `POST /api/auth/verify-email` -> 204 (unknown/expired/consumed 401)
- `POST /api/auth/login` -> 200 `{accessToken, expiresAt}` + refresh cookie (wrong 401, unverified 403)
- `POST /api/auth/refresh` -> 200 new pair (reused/consumed chain 401, missing cookie 401)
- `POST /api/auth/logout` -> 204 + cleared cookie
- `GET /api/auth/me` -> 200 `{id, email}` (Bearer; the protected-resource proof)
- `GET /api/oauth/google/start|callback` -> 501 stubs (`oauth_account` table already exists)

## Deferred (explicitly out)

media-api wiring, gateway, Google round-trip, SMTP, rate limiting, session/JWKS stores,
Caffeine user cache. None change the token contract above.
