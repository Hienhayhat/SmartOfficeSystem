// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-License-Identifier: Apache-2.0
package org.thingsboard.server.dao.sql.smartoffice;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.thingsboard.server.dao.model.sql.smartoffice.SmartOfficePinAccessLogEntity;

import java.util.UUID;

public interface SmartOfficePinAccessLogRepository extends JpaRepository<SmartOfficePinAccessLogEntity, UUID> {

    Page<SmartOfficePinAccessLogEntity> findByTenantIdOrderByAttemptedAtDesc(UUID tenantId, Pageable pageable);

    Page<SmartOfficePinAccessLogEntity> findByTenantIdAndRoomIdOrderByAttemptedAtDesc(UUID tenantId, UUID roomId, Pageable pageable);
}
