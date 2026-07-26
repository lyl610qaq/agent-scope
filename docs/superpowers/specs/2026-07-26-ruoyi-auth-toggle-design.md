# RuoYi Authentication Toggle Design

## Goal

Make `agentscope.auth.enabled` control RuoYi/Sa-Token authentication across
both AgentScope and the Vue frontend.

## Behavior

- The checked-in local fallback is `agentscope.auth.enabled=false`.
- When enabled, AgentScope uses the existing `RuoyiCurrentUserProvider` and
  rejects missing or invalid RuoYi tokens.
- `agentscope.auth.enabled=false` bypasses token parsing and Sa-Token lookup.
- When disabled, every request uses
  `agentscope.auth.anonymous-user-id`, whose default value is `anonymous`.
- Both `CurrentUserProvider.requireUserId` overloads return the configured
  anonymous user ID in disabled mode.
- The Vue frontend reads the backend runtime configuration before installing
  its route guard.
- When authentication is disabled, the frontend skips `/login`, allows all
  workspace routes without a token, and presents an anonymous-mode indicator
  instead of logout controls.
- If runtime configuration cannot be loaded, the frontend fails closed and
  continues to require login.

## Architecture

### Backend

Keep controllers and service APIs unchanged. The existing backend already
selects authentication mode through Spring conditional configuration:

- `RuoyiAuthConfig` remains active when authentication is enabled or the
  property is absent.
- `AuthenticationConfig` provides an anonymous user only when the
  property is explicitly `false`.
- The anonymous configuration provides a `CurrentUserProvider` backed by the
  validated `AuthProperties.anonymousUserId`.
- RuoYi-specific `BearerTokenExtractor`, `SaTokenFacade`, `SaTokenDao`, and
  Redis authentication wiring are not required by the anonymous provider.

This keeps the bypass centralized and prevents individual controllers from
implementing inconsistent authentication exceptions.

### Frontend

`GET /api/config` is public and already returns the backend runtime settings.
The frontend will add `authEnabled` to its `RuntimeConfig` type and load the
runtime configuration before installing Vue Router.

Route decisions receive three inputs: route metadata, token presence, and
whether authentication is required. When `authEnabled` is `false`, protected
routes are allowed and visits to `/login` redirect to `/chat`. When the runtime
request fails or has not returned a value, authentication remains required.

The application shell uses the same runtime value. Anonymous mode displays a
read-only indicator and removes the logout action, avoiding a logout-to-login
loop while the login route is intentionally disabled.

## Configuration

```properties
agentscope.auth.enabled=${AGENTSCOPE_AUTH_ENABLED:false}
agentscope.auth.anonymous-user-id=${AGENTSCOPE_AUTH_ANONYMOUS_USER_ID:anonymous}
```

The current project configuration sets the fallback to `false`, so local runs
use anonymous mode unless `AGENTSCOPE_AUTH_ENABLED=true` is supplied.
Production should explicitly enable authentication unless anonymous
shared-user behavior is intended.

## Validation

Backend tests already verify:

- the anonymous provider returns the configured user ID for servlet requests;
- the anonymous provider returns the configured user ID for raw-token calls;
- the disabled configuration creates the anonymous provider;
- the enabled configuration keeps the RuoYi provider;
- a custom anonymous user ID is honored.

Existing RuoYi token validation tests remain unchanged and continue to prove
the enabled path rejects missing or invalid tokens.

Frontend tests will verify:

- runtime responses expose `authEnabled`;
- authentication-disabled navigation allows protected routes;
- authentication-disabled visits to `/login` redirect to `/chat`;
- authentication-enabled navigation preserves the existing token rules;
- missing runtime configuration uses the secure authentication-required
  fallback;
- application bootstrap loads runtime configuration before router
  installation;
- the application shell shows anonymous mode without logout controls.
