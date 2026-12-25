// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-License-Identifier: Apache-2.0
package org.thingsboard.rule.engine.smartoffice;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.rule.engine.api.RuleEngineDeviceRpcRequest;
import org.thingsboard.rule.engine.api.RuleNode;
import org.thingsboard.rule.engine.api.TbContext;
import org.thingsboard.rule.engine.api.TbNode;
import org.thingsboard.rule.engine.api.TbNodeConfiguration;
import org.thingsboard.rule.engine.api.TbNodeException;
import org.thingsboard.rule.engine.api.util.TbNodeUtils;
import org.thingsboard.server.common.data.AttributeScope;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.EntityType;
import org.thingsboard.server.common.data.alarm.AlarmCreateOrUpdateActiveRequest;
import org.thingsboard.server.common.data.alarm.AlarmSeverity;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.kv.AttributeKvEntry;
import org.thingsboard.server.common.data.msg.TbMsgType;
import org.thingsboard.server.common.data.page.PageData;
import org.thingsboard.server.common.data.page.PageLink;
import org.thingsboard.server.common.data.plugin.ComponentType;
import org.thingsboard.server.common.msg.TbMsg;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Slf4j
@RuleNode(
        type = ComponentType.ACTION,
        name = "smart office automation",
        configClazz = TbSmartOfficeAutomationNodeConfiguration.class,
        nodeDescription = "Evaluates Smart Office thresholds, 10-min PIR occupancy shutoff, 24/7 Server Room alerts, and emergency fail-safe door unlock.",
        nodeDetails = "Processes POST_TELEMETRY_REQUEST messages from ESP32 room nodes and triggers alarms and two-way RPC commands respecting critical_zone_247 and manual_override."
)
public class TbSmartOfficeAutomationNode implements TbNode {

    private static final String ATTR_CRITICAL_ZONE = "critical_zone_247";
    private static final String ATTR_MANUAL_OVERRIDE = "manual_override";
    private static final String ATTR_MANUAL_OVERRIDE_UNTIL = "manual_override_until";

    private TbSmartOfficeAutomationNodeConfiguration config;
    private final Map<DeviceId, Long> lastOccupiedTsMap = new ConcurrentHashMap<>();

    @Override
    public void init(TbContext ctx, TbNodeConfiguration configuration) throws TbNodeException {
        this.config = TbNodeUtils.convert(configuration, TbSmartOfficeAutomationNodeConfiguration.class);
    }

    @Override
    public void onMsg(TbContext ctx, TbMsg msg) {
        if (!msg.isTypeOf(TbMsgType.POST_TELEMETRY_REQUEST) || msg.getOriginator().getEntityType() != EntityType.DEVICE) {
            ctx.tellSuccess(msg);
            return;
        }
        try {
            JsonNode payload = JacksonUtil.toJsonNode(msg.getData());
            DeviceId deviceId = new DeviceId(msg.getOriginator().getId());
            long nowMs = System.currentTimeMillis();

            Map<String, AttributeKvEntry> serverAttrs = ctx.getAttributesService()
                    .findAll(ctx.getTenantId(), deviceId, AttributeScope.SERVER_SCOPE)
                    .get()
                    .stream()
                    .collect(Collectors.toMap(AttributeKvEntry::getKey, e -> e, (a, b) -> b));

            boolean criticalZone = getBoolAttr(serverAttrs, ATTR_CRITICAL_ZONE, false);
            boolean manualOverride = getBoolAttr(serverAttrs, ATTR_MANUAL_OVERRIDE, false);
            long manualOverrideUntil = getLongAttr(serverAttrs, ATTR_MANUAL_OVERRIDE_UNTIL, 0L);
            boolean overrideActive = manualOverride && nowMs < manualOverrideUntil;

            Double temp = firstDouble(payload, "temperature", "temp");
            Double light = firstDouble(payload, "light_level", "lux");
            Double gas = firstDouble(payload, "gas_ppm", "gas");
            Integer pir = payload.hasNonNull("pir") ? payload.get("pir").asInt() : null;

            // 1. Emergency Hazard & Fail-Safe Unlock (#6)
            boolean gasHazard = gas != null && gas > config.getGasThreshold();
            boolean heatHazard = temp != null && temp > config.getCriticalTempThreshold();
            if (gasHazard || heatHazard) {
                String reason = gasHazard ? "Gas/Smoke detected (" + gas + ")" : "Critical heat (" + temp + "C)";
                createCriticalAlarm(ctx, deviceId, "EMERGENCY HAZARD", reason, nowMs);
                broadcastFailSafeUnlock(ctx, reason);
                ctx.tellSuccess(msg);
                return;
            }

            // 2. Server Room 24/7 High-Temp Alert (#7)
            if (criticalZone && temp != null && temp > config.getServerRoomTempThreshold()) {
                createCriticalAlarm(ctx, deviceId, "SERVER ROOM HIGH TEMP",
                        "Server Room temp " + temp + "C > " + config.getServerRoomTempThreshold() + "C", nowMs);
            }

            // 3. Normal Threshold Automation (#5)
            if (temp != null && temp > config.getNormalTempThreshold()) {
                sendStateRpc(ctx, deviceId, "setFan", true);
            }
            if (light != null && light < config.getLightThreshold() && pir != null && pir == 1) {
                sendStateRpc(ctx, deviceId, "setLight", true);
            }

            // 4. 10-minute PIR == 0 Auto-Off (exempt if critical_zone_247 or active manual_override)
            if (pir != null) {
                if (pir == 1) {
                    lastOccupiedTsMap.put(deviceId, nowMs);
                } else if (!criticalZone && !overrideActive) {
                    long lastOccupied = lastOccupiedTsMap.computeIfAbsent(deviceId, k -> nowMs);
                    if (nowMs - lastOccupied >= config.getInactivityTimeoutSec() * 1000L) {
                        sendStateRpc(ctx, deviceId, "setLight", false);
                        sendStateRpc(ctx, deviceId, "setFan", false);
                    }
                }
            }

            ctx.tellSuccess(msg);
        } catch (Exception e) {
            ctx.tellFailure(msg, e);
        }
    }

    @Override
    public void destroy() {
        lastOccupiedTsMap.clear();
    }

    private void createCriticalAlarm(TbContext ctx, DeviceId originator, String alarmType, String message, long nowMs) {
        ObjectNode details = JacksonUtil.newObjectNode();
        details.put("message", message);
        ctx.getAlarmService().createAlarm(AlarmCreateOrUpdateActiveRequest.builder()
                .tenantId(ctx.getTenantId())
                .type(alarmType)
                .originator(originator)
                .severity(AlarmSeverity.CRITICAL)
                .startTs(nowMs)
                .endTs(nowMs)
                .details(details)
                .build());
    }

    private void broadcastFailSafeUnlock(TbContext ctx, String reason) {
        ObjectNode unlockParams = JacksonUtil.newObjectNode();
        unlockParams.put("locked", false);
        unlockParams.put("reason", "FAIL_SAFE_EMERGENCY");

        ObjectNode lcdParams = JacksonUtil.newObjectNode();
        ArrayNode lines = lcdParams.putArray("lines");
        lines.add("EMERGENCY ALERT!");
        lines.add(reason.length() > 20 ? reason.substring(0, 20) : reason);
        lines.add("ALL DOORS UNLOCKED");
        lines.add("EVACUATE IMMEDIATELY");

        PageData<Device> devices = ctx.getDeviceService().findDevicesByTenantId(ctx.getTenantId(), new PageLink(500));
        for (Device device : devices.getData()) {
            sendRpc(ctx, device.getId(), "setDoorLock", unlockParams);
            sendRpc(ctx, device.getId(), "updateLcd", lcdParams);
        }
    }

    private void sendStateRpc(TbContext ctx, DeviceId deviceId, String method, boolean state) {
        ObjectNode params = JacksonUtil.newObjectNode();
        params.put("state", state);
        params.put("source", "RULE");
        sendRpc(ctx, deviceId, method, params);
    }

    private void sendRpc(TbContext ctx, DeviceId deviceId, String method, ObjectNode params) {
        RuleEngineDeviceRpcRequest req = RuleEngineDeviceRpcRequest.builder()
                .tenantId(ctx.getTenantId())
                .deviceId(deviceId)
                .requestUUID(UUID.randomUUID())
                .oneway(true)
                .method(method)
                .body(JacksonUtil.toString(params))
                .expirationTime(System.currentTimeMillis() + config.getRpcTimeoutMs())
                .build();
        ctx.getRpcService().sendRpcRequestToDevice(req, resp -> {
            if (resp.getError().isPresent()) {
                log.debug("Smart Office RPC {} to {} error: {}", method, deviceId, resp.getError().get());
            }
        });
    }

    private Double firstDouble(JsonNode payload, String primaryKey, String aliasKey) {
        if (payload.hasNonNull(primaryKey)) {
            return payload.get(primaryKey).asDouble();
        }
        if (payload.hasNonNull(aliasKey)) {
            return payload.get(aliasKey).asDouble();
        }
        return null;
    }

    private boolean getBoolAttr(Map<String, AttributeKvEntry> attrs, String key, boolean fallback) {
        return attrs.containsKey(key) ? attrs.get(key).getBooleanValue().orElse(fallback) : fallback;
    }

    private long getLongAttr(Map<String, AttributeKvEntry> attrs, String key, long fallback) {
        return attrs.containsKey(key) ? attrs.get(key).getLongValue().orElse(fallback) : fallback;
    }
}
