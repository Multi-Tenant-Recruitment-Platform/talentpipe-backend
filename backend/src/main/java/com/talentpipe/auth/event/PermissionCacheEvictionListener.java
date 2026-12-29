package com.talentpipe.auth.event;

import com.talentpipe.auth.service.RolePermissionResolver;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Evicts cached role permissions strictly after commit to avoid stale repopulation. */
@Component
public class PermissionCacheEvictionListener {

    private final RolePermissionResolver permissionResolver;

    public PermissionCacheEvictionListener(RolePermissionResolver permissionResolver) {
        this.permissionResolver = permissionResolver;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onRolePermissionsChanged(RolePermissionsChangedEvent event) {
        if (event.userId() != null) {
            permissionResolver.evictUser(event.userId());
        }
        if (event.roleId() != null) {
            permissionResolver.evictRole(event.roleId());
        }
    }
}
