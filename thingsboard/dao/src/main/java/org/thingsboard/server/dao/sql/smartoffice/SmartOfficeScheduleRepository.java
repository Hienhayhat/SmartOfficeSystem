// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-License-Identifier: Apache-2.0
package org.thingsboard.server.dao.sql.smartoffice;

import org.springframework.data.jpa.repository.JpaRepository;
import org.thingsboard.server.dao.model.sql.smartoffice.SmartOfficeScheduleEntity;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SmartOfficeScheduleRepository extends JpaRepository<SmartOfficeScheduleEntity, UUID> {

    List<SmartOfficeScheduleEntity> findByTenantIdOrderByCronHhmmAsc(UUID tenantId);

    Optional<SmartOfficeScheduleEntity> findByIdAndTenantId(UUID id, UUID tenantId);

    List<SmartOfficeScheduleEntity> findByEnabledTrueAndCronHhmm(String cronHhmm);
}
