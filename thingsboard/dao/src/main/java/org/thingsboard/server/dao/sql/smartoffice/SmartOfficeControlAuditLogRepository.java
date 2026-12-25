// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-License-Identifier: Apache-2.0
package org.thingsboard.server.dao.sql.smartoffice;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.thingsboard.server.dao.model.sql.smartoffice.SmartOfficeControlAuditLogEntity;

import java.util.UUID;

public interface SmartOfficeControlAuditLogRepository extends JpaRepository<SmartOfficeControlAuditLogEntity, UUID> {

    Page<SmartOfficeControlAuditLogEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId, Pageable pageable);

    Page<SmartOfficeControlAuditLogEntity> findByTenantIdAndRoomIdOrderByCreatedAtDesc(UUID tenantId, UUID roomId, Pageable pageable);
}
