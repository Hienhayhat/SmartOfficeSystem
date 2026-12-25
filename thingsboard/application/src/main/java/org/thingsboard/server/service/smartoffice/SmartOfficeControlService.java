// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-License-Identifier: Apache-2.0
package org.thingsboard.server.service.smartoffice;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.rule.engine.api.AttributesSaveRequest;
import org.thingsboard.server.common.data.AttributeScope;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.EntityType;
import org.thingsboard.server.common.data.asset.Asset;
import org.thingsboard.server.common.data.exception.ThingsboardErrorCode;
import org.thingsboard.server.common.data.exception.ThingsboardException;
import org.thingsboard.server.common.data.id.AssetId;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.id.EntityId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.kv.AttributeKvEntry;
import org.thingsboard.server.common.data.kv.BaseAttributeKvEntry;
import org.thingsboard.server.common.data.kv.BooleanDataEntry;
import org.thingsboard.server.common.data.kv.LongDataEntry;
import org.thingsboard.server.common.data.kv.TsKvEntry;
import org.thingsboard.server.common.data.page.PageData;
import org.thingsboard.server.common.data.page.PageLink;
import org.thingsboard.server.common.data.relation.EntityRelation;
import org.thingsboard.server.common.data.relation.RelationTypeGroup;
import org.thingsboard.server.common.data.rpc.ToDeviceRpcRequestBody;
import org.thingsboard.server.common.msg.rpc.ToDeviceRpcRequest;
import org.thingsboard.server.dao.asset.AssetService;
import org.thingsboard.server.dao.attributes.AttributesService;
import org.thingsboard.server.dao.device.DeviceService;
import org.thingsboard.server.dao.model.sql.smartoffice.SmartOfficeControlAuditLogEntity;
import org.thingsboard.server.dao.model.sql.smartoffice.SmartOfficeScheduleEntity;
import org.thingsboard.server.dao.relation.RelationService;
import org.thingsboard.server.dao.sql.smartoffice.SmartOfficeControlAuditLogRepository;
import org.thingsboard.server.dao.sql.smartoffice.SmartOfficeScheduleRepository;
import org.thingsboard.server.dao.timeseries.TimeseriesService;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.rpc.TbCoreDeviceRpcService;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.FloorplanNodeDto;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.ManualOverrideRequest;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.PowerConsumptionDto;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.RoomControlRequest;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.ScheduleRequest;
import org.thingsboard.server.service.telemetry.TelemetrySubscriptionService;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@TbCoreComponent
@RequiredArgsConstructor
public class SmartOfficeControlService {

    public static final String CRITICAL_ZONE_ATTR = "critical_zone_247";
    public static final String MANUAL_OVERRIDE_ATTR = "manual_override";
    public static final String MANUAL_OVERRIDE_UNTIL_ATTR = "manual_override_until";
    public static final String POWER_RATING_LIGHT_W = "power_rating_light_w";
    public static final String POWER_RATING_FAN_W = "power_rating_fan_w";

    private static final long RPC_TIMEOUT_MS = 10_000L;

    private final AssetService assetService;
    private final DeviceService deviceService;
    private final RelationService relationService;
    private final AttributesService attributesService;
    private final TimeseriesService timeseriesService;
    private final TelemetrySubscriptionService telemetrySubscriptionService;
    private final TbCoreDeviceRpcService deviceRpcService;
    private final SmartOfficeControlAuditLogRepository controlAuditLogRepository;
    private final SmartOfficeScheduleRepository scheduleRepository;

    public List<FloorplanNodeDto> getFloorplan(TenantId tenantId) {
        PageData<Asset> buildings = assetService.findAssetsByTenantIdAndType(tenantId, "Building", new PageLink(100));
        List<FloorplanNodeDto> result = new ArrayList<>();
        for (Asset building : buildings.getData()) {
            result.add(buildTreeNode(tenantId, building));
        }
        return result;
    }

    private FloorplanNodeDto buildTreeNode(TenantId tenantId, Asset asset) {
        List<FloorplanNodeDto> children = new ArrayList<>();
        List<EntityRelation> relations = relationService.findByFrom(tenantId, asset.getId(), RelationTypeGroup.COMMON);
        for (EntityRelation rel : relations) {
            if (!EntityRelation.CONTAINS_TYPE.equals(rel.getType())) {
                continue;
            }
            if (rel.getTo().getEntityType() == EntityType.ASSET) {
                Asset childAsset = assetService.findAssetById(tenantId, new AssetId(rel.getTo().getId()));
                if (childAsset != null) {
                    children.add(buildTreeNode(tenantId, childAsset));
                }
            } else if (rel.getTo().getEntityType() == EntityType.DEVICE) {
                Device device = deviceService.findDeviceById(tenantId, new DeviceId(rel.getTo().getId()));
                if (device != null) {
                    children.add(new FloorplanNodeDto(
                            device.getUuidId(),
                            EntityType.DEVICE.name(),
                            device.getName(),
                            device.getType(),
                            device.getLabel(),
                            readServerAttrsMap(tenantId, device.getId()),
                            List.of()
                    ));
                }
            }
        }
        return new FloorplanNodeDto(
                asset.getUuidId(),
                EntityType.ASSET.name(),
                asset.getName(),
                asset.getType(),
                asset.getLabel(),
                readServerAttrsMap(tenantId, asset.getId()),
                children
        );
    }

    private Map<String, Object> readServerAttrsMap(TenantId tenantId, EntityId entityId) {
        Map<String, Object> map = new LinkedHashMap<>();
        try {
            List<AttributeKvEntry> entries = attributesService.findAll(tenantId, entityId, AttributeScope.SERVER_SCOPE).get();
            for (AttributeKvEntry entry : entries) {
                map.put(entry.getKey(), entry.getValue());
            }
        } catch (Exception e) {
            log.debug("Failed to read server attributes for {}", entityId, e);
        }
        return map;
    }

    public JsonNode controlRoomDevice(SecurityUser user, UUID roomId, RoomControlRequest req) throws ThingsboardException {
        TenantId tenantId = user.getTenantId();
        Device device = resolveRoomDevice(tenantId, roomId);
        JsonNode response = sendRpcAndAwait(tenantId, device.getId(), req.method(), req.params(), user);
        recordControlAudit(tenantId.getId(), roomId, device.getUuidId(), "USER", user.getUuidId(), user.getEmail(), req.method(), req.params());
        return response;
    }

    public Map<String, Object> setManualOverride(SecurityUser user, UUID roomId, ManualOverrideRequest req) throws ThingsboardException {
        TenantId tenantId = user.getTenantId();
        Device device = resolveRoomDevice(tenantId, roomId);
        long nowMs = System.currentTimeMillis();
        int durationMinutes = req.durationMinutes() != null ? req.durationMinutes() : 60;
        long untilMs = req.enabled() ? nowMs + TimeUnit.MINUTES.toMillis(durationMinutes) : 0L;

        List<AttributeKvEntry> attrs = List.of(
                new BaseAttributeKvEntry(new BooleanDataEntry(MANUAL_OVERRIDE_ATTR, req.enabled()), nowMs),
                new BaseAttributeKvEntry(new LongDataEntry(MANUAL_OVERRIDE_UNTIL_ATTR, untilMs), nowMs)
        );
        saveAttributes(tenantId, new AssetId(roomId), AttributeScope.SERVER_SCOPE, attrs, false);
        saveAttributes(tenantId, device.getId(), AttributeScope.SERVER_SCOPE, attrs, false);
        saveAttributes(tenantId, device.getId(), AttributeScope.SHARED_SCOPE, attrs, true);

        ObjectNode params = JacksonUtil.newObjectNode();
        params.put("enabled", req.enabled());
        params.put("untilMs", untilMs);
        recordControlAudit(tenantId.getId(), roomId, device.getUuidId(), "USER", user.getUuidId(), user.getEmail(), "setManualOverride", params);

        return Map.of("roomId", roomId, "manual_override", req.enabled(), "manual_override_until", untilMs);
    }

    public int emergencyUnlockAll(SecurityUser user) {
        TenantId tenantId = user.getTenantId();
        PageData<Asset> rooms = assetService.findAssetsByTenantIdAndType(tenantId, "Room", new PageLink(500));
        ObjectNode params = JacksonUtil.newObjectNode();
        params.put("locked", false);
        params.put("reason", "FAIL_SAFE_EMERGENCY");
        int count = 0;
        for (Asset room : rooms.getData()) {
            try {
                Device device = resolveRoomDevice(tenantId, room.getUuidId());
                sendRpcFireAndForget(tenantId, device.getId(), "setDoorLock", params, user);
                recordControlAudit(tenantId.getId(), room.getUuidId(), device.getUuidId(), "EMERGENCY",
                        user.getUuidId(), user.getEmail(), "setDoorLock", params);
                count++;
            } catch (Exception e) {
                log.warn("Emergency unlock skipped for room {}: {}", room.getName(), e.getMessage());
            }
        }
        return count;
    }

    public Page<SmartOfficeControlAuditLogEntity> listControlAuditLogs(UUID tenantId, UUID roomId, int page, int size) {
        PageRequest pageable = PageRequest.of(page, Math.min(size, 200));
        if (roomId != null) {
            return controlAuditLogRepository.findByTenantIdAndRoomIdOrderByCreatedAtDesc(tenantId, roomId, pageable);
        }
        return controlAuditLogRepository.findByTenantIdOrderByCreatedAtDesc(tenantId, pageable);
    }

    public List<PowerConsumptionDto> estimatePowerConsumption(TenantId tenantId, long startTs, long endTs) {
        PageData<Asset> rooms = assetService.findAssetsByTenantIdAndType(tenantId, "Room", new PageLink(500));
        List<PowerConsumptionDto> reports = new ArrayList<>();
        for (Asset room : rooms.getData()) {
            try {
                Device device = resolveRoomDevice(tenantId, room.getUuidId());
                Map<String, Object> attrs = readServerAttrsMap(tenantId, device.getId());
                double lightW = toDouble(attrs.get(POWER_RATING_LIGHT_W), 40.0);
                double fanW = toDouble(attrs.get(POWER_RATING_FAN_W), 65.0);

                List<TsKvEntry> latest = timeseriesService.findLatest(tenantId, device.getId(), List.of("light_on", "fan_on")).get();
                double windowHours = Math.max(0.0, (endTs - startTs) / 3_600_000.0);
                boolean lightOn = latest.stream().anyMatch(e -> "light_on".equals(e.getKey()) && e.getBooleanValue().orElse(false));
                boolean fanOn = latest.stream().anyMatch(e -> "fan_on".equals(e.getKey()) && e.getBooleanValue().orElse(false));

                double lightHours = lightOn ? windowHours : 0.0;
                double fanHours = fanOn ? windowHours : 0.0;
                double kwh = ((lightW * lightHours) + (fanW * fanHours)) / 1000.0;
                reports.add(new PowerConsumptionDto(room.getUuidId(), room.getName(), Math.round(kwh * 1000.0) / 1000.0, lightHours, fanHours));
            } catch (Exception e) {
                log.debug("Skipping power report for room {}: {}", room.getName(), e.getMessage());
            }
        }
        return reports;
    }

    public String exportPowerReportCsv(TenantId tenantId, long startTs, long endTs) {
        StringBuilder sb = new StringBuilder("roomId,roomName,estimatedKwh,lightHours,fanHours\n");
        for (PowerConsumptionDto row : estimatePowerConsumption(tenantId, startTs, endTs)) {
            sb.append(row.roomId()).append(',')
              .append('"').append(row.roomName().replace("\"", "\"\"")).append('"').append(',')
              .append(row.estimatedKwh()).append(',')
              .append(row.lightHours()).append(',')
              .append(row.fanHours()).append('\n');
        }
        return sb.toString();
    }

    public List<SmartOfficeScheduleEntity> listSchedules(UUID tenantId) {
        return scheduleRepository.findByTenantIdOrderByCronHhmmAsc(tenantId);
    }

    public SmartOfficeScheduleEntity createSchedule(SecurityUser user, ScheduleRequest req) {
        Instant now = Instant.now();
        SmartOfficeScheduleEntity entity = new SmartOfficeScheduleEntity();
        entity.setId(UUID.randomUUID());
        entity.setTenantId(user.getTenantId().getId());
        entity.setName(req.name());
        entity.setTargetZoneType(req.targetZoneType());
        entity.setCronHhmm(req.cronHhmm());
        entity.setCommandMethod(req.commandMethod());
        entity.setCommandParams(req.commandParams());
        entity.setEnabled(req.enabled());
        entity.setCreatedByUserId(user.getUuidId());
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        return scheduleRepository.save(entity);
    }

    public SmartOfficeScheduleEntity updateSchedule(UUID tenantId, UUID scheduleId, ScheduleRequest req) throws ThingsboardException {
        SmartOfficeScheduleEntity entity = scheduleRepository.findByIdAndTenantId(scheduleId, tenantId)
                .orElseThrow(() -> new ThingsboardException("Schedule not found", ThingsboardErrorCode.ITEM_NOT_FOUND));
        entity.setName(req.name());
        entity.setTargetZoneType(req.targetZoneType());
        entity.setCronHhmm(req.cronHhmm());
        entity.setCommandMethod(req.commandMethod());
        entity.setCommandParams(req.commandParams());
        entity.setEnabled(req.enabled());
        entity.setUpdatedAt(Instant.now());
        return scheduleRepository.save(entity);
    }

    public void deleteSchedule(UUID tenantId, UUID scheduleId) throws ThingsboardException {
        SmartOfficeScheduleEntity entity = scheduleRepository.findByIdAndTenantId(scheduleId, tenantId)
                .orElseThrow(() -> new ThingsboardException("Schedule not found", ThingsboardErrorCode.ITEM_NOT_FOUND));
        scheduleRepository.delete(entity);
    }

    public Device resolveRoomDevice(TenantId tenantId, UUID roomId) throws ThingsboardException {
        List<EntityRelation> relations = relationService.findByFrom(tenantId, new AssetId(roomId), RelationTypeGroup.COMMON);
        for (EntityRelation rel : relations) {
            if (EntityRelation.CONTAINS_TYPE.equals(rel.getType()) && rel.getTo().getEntityType() == EntityType.DEVICE) {
                Device device = deviceService.findDeviceById(tenantId, new DeviceId(rel.getTo().getId()));
                if (device != null) {
                    return device;
                }
            }
        }
        throw new ThingsboardException("No ESP32 device linked to room " + roomId, ThingsboardErrorCode.ITEM_NOT_FOUND);
    }

    public void sendRpcFireAndForget(TenantId tenantId, DeviceId deviceId, String method, JsonNode params, SecurityUser user) {
        ToDeviceRpcRequest rpcRequest = new ToDeviceRpcRequest(
                UUID.randomUUID(), tenantId, deviceId, true,
                System.currentTimeMillis() + RPC_TIMEOUT_MS,
                new ToDeviceRpcRequestBody(method, JacksonUtil.toString(params)),
                false, null, null
        );
        deviceRpcService.processRestApiRpcRequest(rpcRequest, resp -> {
            if (resp.getError().isPresent()) {
                log.debug("Fire-and-forget RPC {} to {} error: {}", method, deviceId, resp.getError().get());
            }
        }, user);
    }

    private JsonNode sendRpcAndAwait(TenantId tenantId, DeviceId deviceId, String method, JsonNode params, SecurityUser user)
            throws ThingsboardException {
        CompletableFuture<JsonNode> future = new CompletableFuture<>();
        ToDeviceRpcRequest rpcRequest = new ToDeviceRpcRequest(
                UUID.randomUUID(), tenantId, deviceId, false,
                System.currentTimeMillis() + RPC_TIMEOUT_MS,
                new ToDeviceRpcRequestBody(method, JacksonUtil.toString(params)),
                false, null, null
        );
        deviceRpcService.processRestApiRpcRequest(rpcRequest, resp -> {
            if (resp.getError().isPresent()) {
                future.completeExceptionally(new ThingsboardException(
                        "Device RPC failed: " + resp.getError().get(),
                        ThingsboardErrorCode.GENERAL
                ));
            } else {
                String body = resp.getResponse().orElse("{}");
                future.complete(JacksonUtil.toJsonNode(body.isBlank() ? "{}" : body));
            }
        }, user);
        try {
            return future.get(RPC_TIMEOUT_MS + 1000L, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            if (e.getCause() instanceof ThingsboardException tbe) {
                throw tbe;
            }
            throw new ThingsboardException("Device RPC timeout or error: " + e.getMessage(), ThingsboardErrorCode.GENERAL);
        }
    }

    public void recordControlAudit(UUID tenantId, UUID roomId, UUID deviceId, String actorType,
                                   UUID actorUserId, String actorName, String method, JsonNode params) {
        SmartOfficeControlAuditLogEntity entity = new SmartOfficeControlAuditLogEntity();
        entity.setId(UUID.randomUUID());
        entity.setTenantId(tenantId);
        entity.setRoomId(roomId);
        entity.setDeviceId(deviceId);
        entity.setActorType(actorType);
        entity.setActorUserId(actorUserId);
        entity.setActorName(actorName);
        entity.setCommandMethod(method);
        entity.setCommandParams(params);
        entity.setCreatedAt(Instant.now());
        controlAuditLogRepository.save(entity);
    }

    private void saveAttributes(TenantId tenantId, EntityId entityId, AttributeScope scope,
                                List<AttributeKvEntry> entries, boolean notifyDevice) {
        telemetrySubscriptionService.saveAttributesInternal(
                AttributesSaveRequest.builder()
                        .tenantId(tenantId)
                        .entityId(entityId)
                        .scope(scope)
                        .entries(entries)
                        .notifyDevice(notifyDevice)
                        .build()
        );
    }

    private double toDouble(Object val, double fallback) {
        if (val instanceof Number n) {
            return n.doubleValue();
        }
        return fallback;
    }
}
