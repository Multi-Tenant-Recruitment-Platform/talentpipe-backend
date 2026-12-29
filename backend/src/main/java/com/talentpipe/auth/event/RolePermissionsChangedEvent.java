package com.talentpipe.auth.event;

import java.util.UUID;

/**
 * Published whenever a member's role or a role's permissions change so cache
 * eviction happens strictly after the DB transaction commits.
 */
public record RolePermissionsChangedEvent(UUID userId, UUID roleId) {

    public static RolePermissionsChangedEvent forUser(UUID userId) {
        return new RolePermissionsChangedEvent(userId, null);
    }

    public static RolePermissionsChangedEvent forRole(UUID roleId) {
        return new RolePermissionsChangedEvent(null, roleId);
    }
}
