// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-License-Identifier: Apache-2.0
package org.thingsboard.server.service.smartoffice;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.thingsboard.server.common.data.AttributeScope;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.asset.Asset;
import org.thingsboard.server.common.data.id.AssetId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.kv.AttributeKvEntry;
import org.thingsboard.server.common.data.page.PageData;
import org.thingsboard.server.common.data.page.PageLink;
import org.thingsboard.server.dao.asset.AssetService;
import org.thingsboard.server.dao.attributes.AttributesService;
import org.thingsboard.server.dao.model.sql.smartoffice.SmartOfficeScheduleEntity;
import org.thingsboard.server.dao.sql.smartoffice.SmartOfficeScheduleRepository;
import org.thingsboard.server.queue.util.TbCoreComponent;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Slf4j
@Service
@TbCoreComponent
@RequiredArgsConstructor
public class SmartOfficeSchedulerService {

    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    private final SmartOfficeScheduleRepository scheduleRepository;
    private final AssetService assetService;
    private final AttributesService attributesService;
    private final SmartOfficeControlService controlService;

    @Scheduled(cron = "0 * * * * *")
    public void runWorkingHoursSchedules() {
        String currentHhmm = LocalTime.now().format(HH_MM);
        List<SmartOfficeScheduleEntity> dueSchedules = scheduleRepository.findByEnabledTrueAndCronHhmm(currentHhmm);
        if (dueSchedules.isEmpty()) {
            return;
        }
        long nowMs = System.currentTimeMillis();
        for (SmartOfficeScheduleEntity schedule : dueSchedules) {
            TenantId tenantId = TenantId.fromUUID(schedule.getTenantId());
            PageData<Asset> rooms = assetService.findAssetsByTenantIdAndType(tenantId, "Room", new PageLink(500));
            for (Asset room : rooms.getData()) {
                try {
                    Map<String, AttributeKvEntry> attrs = attributesService
                            .findAll(tenantId, new AssetId(room.getUuidId()), AttributeScope.SERVER_SCOPE)
                            .get()
                            .stream()
                            .collect(Collectors.toMap(AttributeKvEntry::getKey, e -> e, (a, b) -> b));

                    boolean criticalZone = attrs.containsKey(SmartOfficeControlService.CRITICAL_ZONE_ATTR)
                            && attrs.get(SmartOfficeControlService.CRITICAL_ZONE_ATTR).getBooleanValue().orElse(false);
                    if (criticalZone) {
                        continue; // 24/7 Server Room exemption
                    }

                    boolean manualOverride = attrs.containsKey(SmartOfficeControlService.MANUAL_OVERRIDE_ATTR)
                            && attrs.get(SmartOfficeControlService.MANUAL_OVERRIDE_ATTR).getBooleanValue().orElse(false);
                    long overrideUntil = attrs.containsKey(SmartOfficeControlService.MANUAL_OVERRIDE_UNTIL_ATTR)
                            ? attrs.get(SmartOfficeControlService.MANUAL_OVERRIDE_UNTIL_ATTR).getLongValue().orElse(0L)
                            : 0L;
                    if (manualOverride && nowMs < overrideUntil) {
                        continue; // Active manual_override exemption
                    }

                    String zoneType = attrs.containsKey(SmartOfficeRoleService.ZONE_TYPE_ATTR)
                            ? attrs.get(SmartOfficeRoleService.ZONE_TYPE_ATTR).getStrValue().orElse(SmartOfficeRoleService.ZONE_OFFICE)
                            : SmartOfficeRoleService.ZONE_OFFICE;
                    if (!"ALL".equalsIgnoreCase(schedule.getTargetZoneType())
                            && !schedule.getTargetZoneType().equalsIgnoreCase(zoneType)) {
                        continue;
                    }

                    Device device = controlService.resolveRoomDevice(tenantId, room.getUuidId());
                    controlService.sendRpcFireAndForget(tenantId, device.getId(), schedule.getCommandMethod(), schedule.getCommandParams(), null);
                    controlService.recordControlAudit(
                            tenantId.getId(), room.getUuidId(), device.getUuidId(),
                            "SCHEDULE", null, "Schedule: " + schedule.getName(),
                            schedule.getCommandMethod(), schedule.getCommandParams()
                    );
                } catch (Exception e) {
                    log.warn("Schedule {} failed for room {}: {}", schedule.getName(), room.getName(), e.getMessage());
                }
            }
        }
    }
}
