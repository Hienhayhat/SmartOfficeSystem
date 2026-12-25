// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-License-Identifier: Apache-2.0
package org.thingsboard.server.dao.model.sql.smartoffice;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

import java.time.Instant;
import java.util.UUID;

@Data
@Entity
@Table(name = "smart_office_pin_access_log")
public class SmartOfficePinAccessLogEntity {

    @Id
    @Column(name = "id", columnDefinition = "uuid")
    private UUID id;

    @Column(name = "tenant_id", nullable = false, columnDefinition = "uuid")
    private UUID tenantId;

    @Column(name = "room_id", nullable = false, columnDefinition = "uuid")
    private UUID roomId;

    @Column(name = "device_id", nullable = false, columnDefinition = "uuid")
    private UUID deviceId;

    @Column(name = "pin_id", columnDefinition = "uuid")
    private UUID pinId;

    @Column(name = "access_level")
    private Short accessLevel;

    @Column(name = "granted", nullable = false)
    private boolean granted;

    @Column(name = "reason", nullable = false, length = 64)
    private String reason;

    @Column(name = "attempted_at", nullable = false)
    private Instant attemptedAt;
}
