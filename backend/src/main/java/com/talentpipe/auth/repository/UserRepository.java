package com.talentpipe.auth.repository;

import com.talentpipe.auth.entity.RoleName;
import com.talentpipe.auth.entity.SystemRole;
import com.talentpipe.auth.entity.User;
import com.talentpipe.auth.entity.UserStatus;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Persistence access for users — private to the auth module by convention. */
public interface UserRepository extends JpaRepository<User, UUID> {

    /**
     * Login lookup. Users are unique per (tenant_id, email) — the same email
     * may exist in several tenants, so the tenant must always be part of the
     * lookup key.
     */
    Optional<User> findByTenantIdAndEmail(UUID tenantId, String email);

    /**
     * SUPER_ADMIN lookup. Platform operators have {@code tenant_id IS NULL},
     * and SQL equality never matches NULL — passing {@code null} to
     * {@link #findByTenantIdAndEmail} silently returns nothing, so the null
     * case needs this dedicated {@code IS NULL} query.
     */
    Optional<User> findByTenantIdIsNullAndEmail(String email);

    boolean existsByTenantIdAndEmail(UUID tenantId, String email);

    /** Global email lookup used by the tenant-agnostic forgot-password flow. */
    List<User> findAllByEmail(String email);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM User u WHERE u.id = :id")
    Optional<User> findByIdForUpdate(@Param("id") UUID id);

    /** Team listing for a tenant (PB-003/PB-004), newest members last. */
    List<User> findAllByTenantIdOrderByCreatedAtAsc(UUID tenantId);

    /** The given users, as far as they belong to the tenant; ids from elsewhere are left out. */
    List<User> findAllByTenantIdAndIdIn(UUID tenantId, Collection<UUID> ids);

    // ---------------------------------------------------------------- roles

    /** Everyone holding a role, whatever their status — used when a role is deleted. */
    List<User> findAllByTenantRoleId(UUID tenantRoleId);

    /** Members of a role, whatever their status, invitations included. */
    long countByTenantRoleId(UUID tenantRoleId);

    /** How many people of a given status hold a default role — used to protect the last Owner. */
    long countByTenantIdAndTenantRole_SystemRoleAndStatus(UUID tenantId, SystemRole systemRole, UserStatus status);

    /** Member count per role, for the roles list: rows of [roleId, count]. */
    @Query("""
            select u.tenantRole.id, count(u)
            from User u
            where u.tenantId = :tenantId and u.tenantRole is not null
            group by u.tenantRole.id
            """)
    List<Object[]> countMembersByRole(@Param("tenantId") UUID tenantId);

    List<User> findAllByTenantIdAndRoleNameIn(UUID tenantId, Collection<RoleName> roles);

    /**
     * Active members of one company whose role holds {@code permission}. The
     * Owner role holds every permission without storing them, so it always
     * matches. For deciding who hears about something, by what they may do
     * rather than what their role is called.
     */
    @Query("""
            select u from User u join u.tenantRole r
            where u.tenantId = :tenantId
              and u.status = com.talentpipe.auth.entity.UserStatus.ACTIVE
              and (r.systemRole = com.talentpipe.auth.entity.SystemRole.OWNER
                   or :permission member of r.permissionKeys)
            """)
    List<User> findActiveMembersHolding(@Param("tenantId") UUID tenantId, @Param("permission") String permission);

    /**
     * Active members of one company whose first name, last name, full name or
     * email starts with {@code prefix}, by name. {@code prefix} is already
     * lower-cased, has LIKE's wildcards escaped with {@code \}, and ends in
     * {@code %}. The V25 prefix indexes serve the first three tests.
     */
    @Query("""
            select u from User u
            where u.tenantId = :tenantId
              and u.status = com.talentpipe.auth.entity.UserStatus.ACTIVE
              and (lower(u.firstName) like :prefix escape '\\'
                   or lower(u.lastName) like :prefix escape '\\'
                   or lower(u.email) like :prefix escape '\\'
                   or lower(concat(u.firstName, ' ', u.lastName)) like :prefix escape '\\')
            order by lower(u.firstName), lower(u.lastName), u.id
            """)
    List<User> searchActiveByPrefix(@Param("tenantId") UUID tenantId, @Param("prefix") String prefix,
                                    Pageable limit);
}
