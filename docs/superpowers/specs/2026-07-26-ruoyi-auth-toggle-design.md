# RuoYi Authentication Toggle Design

## Goal

Make `agentscope.auth.enabled` fully control whether AgentScope validates
RuoYi/Sa-Token credentials.

## Behavior

- `agentscope.auth.enabled=true` remains the secure default.
- When enabled, AgentScope uses the existing `RuoyiCurrentUserProvider` and
  rejects missing or invalid RuoYi tokens.
- `agentscope.auth.enabled=false` bypasses token parsing and Sa-Token lookup.
- When disabled, every request uses
  `agentscope.auth.anonymous-user-id`, whose default value is `anonymous`.
- Both `CurrentUserProvider.requireUserId` overloads return the configured
  anonymous user ID in disabled mode.

## Architecture

Keep controllers and service APIs unchanged. Authentication mode is selected
through Spring conditional configuration:

- `RuoyiAuthConfig` remains active when authentication is enabled or the
  property is absent.
- A new anonymous authentication configuration is active only when the
  property is explicitly `false`.
- The anonymous configuration provides a `CurrentUserProvider` backed by the
  validated `AuthProperties.anonymousUserId`.
- RuoYi-specific `BearerTokenExtractor`, `SaTokenFacade`, `SaTokenDao`, and
  Redis authentication wiring are not required by the anonymous provider.

This keeps the bypass centralized and prevents individual controllers from
implementing inconsistent authentication exceptions.

## Configuration

```properties
agentscope.auth.enabled=${AGENTSCOPE_AUTH_ENABLED:true}
agentscope.auth.anonymous-user-id=${AGENTSCOPE_AUTH_ANONYMOUS_USER_ID:anonymous}
```

Local development may set `AGENTSCOPE_AUTH_ENABLED=false`. Production should
leave authentication enabled unless anonymous shared-user behavior is
explicitly intended.

## Validation

Tests will verify:

- the anonymous provider returns the configured user ID for servlet requests;
- the anonymous provider returns the configured user ID for raw-token calls;
- the disabled configuration creates the anonymous provider;
- the enabled configuration keeps the RuoYi provider;
- the default property remains authentication-enabled;
- a custom anonymous user ID is honored.

Existing RuoYi token validation tests remain unchanged and continue to prove
the enabled path rejects missing or invalid tokens.
