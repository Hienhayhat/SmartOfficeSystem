// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-License-Identifier: Apache-2.0
package org.thingsboard.server.dao.model.sql.smartoffice;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;
import org.hibernate.annotations.JdbcType;
import org.hibernate.dialect.type.PostgreSQLJsonPGObjectJsonbType;
import org.thingsboard.server.dao.util.mapping.JsonConverter;

import java.time.Instant;
import java.util.UUID;

@Data
@Entity
@Table(name = "smart_office_schedule")
public class SmartOfficeScheduleEntity {

    @Id
    @Column(name = "id", columnDefinition = "uuid")
    private UUID id;

    @Column(name = "tenant_id", nullable = false, columnDefinition = "uuid")
    private UUID tenantId;

    @Column(name = "name", nullable = false, length = 128)
    private String name;

    @Column(name = "target_zone_type", nullable = false, length = 32)
    private String targetZoneType;

    @Column(name = "cron_hhmm", nullable = false, length = 5)
    private String cronHhmm;

    @Column(name = "command_method", nullable = false, length = 32)
    private String commandMethod;

    @Convert(converter = JsonConverter.class)
    @JdbcType(PostgreSQLJsonPGObjectJsonbType.class)
    @Column(name = "command_params", nullable = false, columnDefinition = "jsonb")
    private JsonNode commandParams;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    @Column(name = "created_by_user_id", nullable = false, columnDefinition = "uuid")
    private UUID createdByUserId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
