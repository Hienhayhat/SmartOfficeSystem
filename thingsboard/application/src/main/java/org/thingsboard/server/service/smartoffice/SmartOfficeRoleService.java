// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-License-Identifier: Apache-2.0
package org.thingsboard.server.service.smartoffice;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.thingsboard.server.common.data.AttributeScope;
import org.thingsboard.server.common.data.exception.ThingsboardErrorCode;
import org.thingsboard.server.common.data.exception.ThingsboardException;
import org.thingsboard.server.common.data.id.AssetId;
import org.thingsboard.server.common.data.kv.AttributeKvEntry;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.dao.attributes.AttributesService;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.security.model.SecurityUser;

import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;

@Service
@TbCoreComponent
@RequiredArgsConstructor
public class SmartOfficeRoleService {

    public static final String ZONE_TYPE_ATTR = "zone_type";
    public static final String ZONE_COMMON = "COMMON";
    public static final String ZONE_OFFICE = "OFFICE";
    public static final String ZONE_DIRECTOR_OFFICE = "DIRECTOR_OFFICE";
    public static final String ZONE_SERVER_ROOM = "SERVER_ROOM";

    private final AttributesService attributesService;

    public SmartOfficeRole resolveRole(SecurityUser user) {
        if (user == null) {
            return SmartOfficeRole.EMPLOYEE;
        }
        if (user.getAuthority() == Authority.SYS_ADMIN || user.getAuthority() == Authority.TENANT_ADMIN) {
            return SmartOfficeRole.IT_ADMIN;
        }
        JsonNode additionalInfo = user.getAdditionalInfo();
        if (additionalInfo != null && additionalInfo.hasNonNull("smartOfficeRole")) {
            return SmartOfficeRole.fromString(additionalInfo.get("smartOfficeRole").asText());
        }
        return SmartOfficeRole.EMPLOYEE;
    }

    public void requireRole(SecurityUser user, SmartOfficeRole... allowed) throws ThingsboardException {
        SmartOfficeRole role = resolveRole(user);
        boolean ok = Arrays.stream(allowed).anyMatch(r -> r == role);
        if (!ok) {
            throw new ThingsboardException(
                    "Forbidden: role " + role + " is not permitted for this operation",
                    ThingsboardErrorCode.PERMISSION_DENIED
            );
        }
    }

    public String getRoomZoneType(SecurityUser user, UUID roomId) {
        try {
            Optional<AttributeKvEntry> entry = attributesService
                    .find(user.getTenantId(), new AssetId(roomId), AttributeScope.SERVER_SCOPE, ZONE_TYPE_ATTR)
                    .get();
            return entry.map(e -> e.getStrValue().orElse(ZONE_OFFICE)).orElse(ZONE_OFFICE);
        } catch (Exception e) {
            return ZONE_OFFICE;
        }
    }

    public void requireRoomControlPermission(SecurityUser user, UUID roomId) throws ThingsboardException {
        SmartOfficeRole role = resolveRole(user);
        switch (role) {
            case IT_ADMIN -> {
                // Full access to all rooms including SERVER_ROOM
            }
            case DIRECTOR -> {
                String zoneType = getRoomZoneType(user, roomId);
                if (!ZONE_DIRECTOR_OFFICE.equalsIgnoreCase(zoneType)) {
                    throw new ThingsboardException(
                            "Forbidden: Director can only control DIRECTOR_OFFICE",
                            ThingsboardErrorCode.PERMISSION_DENIED
                    );
                }
            }
            case HR_RECEPTIONIST -> {
                String zoneType = getRoomZoneType(user, roomId);
                if (!ZONE_COMMON.equalsIgnoreCase(zoneType)) {
                    throw new ThingsboardException(
                            "Forbidden: HR/Receptionist can only control COMMON areas",
                            ThingsboardErrorCode.PERMISSION_DENIED
                    );
                }
            }
            case EMPLOYEE -> throw new ThingsboardException(
                    "Forbidden: Employee does not have device control permissions",
                    ThingsboardErrorCode.PERMISSION_DENIED
            );
        }
    }
}
