// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-License-Identifier: Apache-2.0
package org.thingsboard.server.dao.sql.smartoffice;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.thingsboard.server.dao.model.sql.smartoffice.SmartOfficePinCodeEntity;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SmartOfficePinCodeRepository extends JpaRepository<SmartOfficePinCodeEntity, UUID> {

    List<SmartOfficePinCodeEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);

    Optional<SmartOfficePinCodeEntity> findByIdAndTenantId(UUID id, UUID tenantId);

    @Query("SELECT p FROM SmartOfficePinCodeEntity p " +
            "WHERE p.tenantId = :tenantId " +
            "AND p.revoked = false " +
            "AND p.validFrom <= :now " +
            "AND (p.expiresAt IS NULL OR p.expiresAt > :now) " +
            "AND (p.roomId IS NULL OR p.roomId = :roomId)")
    List<SmartOfficePinCodeEntity> findActiveCandidatesForRoom(@Param("tenantId") UUID tenantId,
                                                               @Param("roomId") UUID roomId,
                                                               @Param("now") Instant now);
}
