// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-License-Identifier: Apache-2.0
package org.thingsboard.server.service.smartoffice;

import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.AttributeScope;
import org.thingsboard.server.common.data.alarm.AlarmCreateOrUpdateActiveRequest;
import org.thingsboard.server.common.data.alarm.AlarmSeverity;
import org.thingsboard.server.common.data.exception.ThingsboardErrorCode;
import org.thingsboard.server.common.data.exception.ThingsboardException;
import org.thingsboard.server.common.data.id.AssetId;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.kv.AttributeKvEntry;
import org.thingsboard.server.dao.attributes.AttributesService;
import org.thingsboard.server.dao.model.sql.smartoffice.SmartOfficePinAccessLogEntity;
import org.thingsboard.server.dao.model.sql.smartoffice.SmartOfficePinCodeEntity;
import org.thingsboard.server.dao.sql.smartoffice.SmartOfficePinAccessLogRepository;
import org.thingsboard.server.dao.sql.smartoffice.SmartOfficePinCodeRepository;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.CreateGuestPinRequest;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.CreatePermanentPinRequest;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.PinDto;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.ValidatePinResponse;
import org.thingsboard.server.service.telemetry.AlarmSubscriptionService;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Service
@TbCoreComponent
@RequiredArgsConstructor
public class SmartOfficePinService {

    private static final String REQUIRED_ACCESS_LEVEL_ATTR = "required_access_level";
    private static final String PIN_TYPE_PERMANENT = "PERMANENT";
    private static final String PIN_TYPE_GUEST = "GUEST_TEMP";
    private static final int MAX_CONSECUTIVE_FAILURES = 5;
    private static final long LOCKOUT_DURATION_MS = 60_000L;

    private static final class FailureState {
        int count;
        long lockedUntilMs;
    }

    private final Map<UUID, FailureState> failureByDevice = new ConcurrentHashMap<>();

    private final SmartOfficePinCodeRepository pinCodeRepository;
    private final SmartOfficePinAccessLogRepository pinAccessLogRepository;
    private final AttributesService attributesService;
    private final AlarmSubscriptionService alarmSubscriptionService;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    public List<PinDto> listPins(UUID tenantId) {
        return pinCodeRepository.findByTenantIdOrderByCreatedAtDesc(tenantId).stream()
                .map(this::toDto)
                .toList();
    }

    @Transactional
    public PinDto createPermanentPin(SecurityUser user, CreatePermanentPinRequest req) {
        Instant now = Instant.now();
        SmartOfficePinCodeEntity entity = new SmartOfficePinCodeEntity();
        entity.setId(UUID.randomUUID());
        entity.setTenantId(user.getTenantId().getId());
        entity.setRoomId(req.roomId());
        entity.setPinHash(passwordEncoder.encode(req.pin()));
        entity.setPinLast2(req.pin().substring(Math.max(0, req.pin().length() - 2)));
        entity.setLabel(req.label());
        entity.setPinType(PIN_TYPE_PERMANENT);
        entity.setAccessLevel(req.accessLevel());
        entity.setOwnerUserId(req.ownerUserId());
        entity.setCreatedByUserId(user.getUuidId());
        entity.setValidFrom(now);
        entity.setUsedCount(0);
        entity.setRevoked(false);
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        return toDto(pinCodeRepository.save(entity));
    }

    @Transactional
    public PinDto createGuestPin(SecurityUser user, CreateGuestPinRequest req) throws ThingsboardException {
        Instant now = Instant.now();
        Instant validFrom = req.validFrom() != null ? req.validFrom() : now;
        if (!req.expiresAt().isAfter(validFrom)) {
            throw new ThingsboardException("expiresAt must be after validFrom", ThingsboardErrorCode.BAD_REQUEST_PARAMS);
        }
        SmartOfficePinCodeEntity entity = new SmartOfficePinCodeEntity();
        entity.setId(UUID.randomUUID());
        entity.setTenantId(user.getTenantId().getId());
        entity.setRoomId(req.roomId());
        entity.setPinHash(passwordEncoder.encode(req.pin()));
        entity.setPinLast2(req.pin().substring(Math.max(0, req.pin().length() - 2)));
        entity.setLabel(req.label());
        entity.setPinType(PIN_TYPE_GUEST);
        entity.setAccessLevel((short) 0);
        entity.setCreatedByUserId(user.getUuidId());
        entity.setValidFrom(validFrom);
        entity.setExpiresAt(req.expiresAt());
        entity.setMaxUses(req.maxUses());
        entity.setUsedCount(0);
        entity.setRevoked(false);
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        return toDto(pinCodeRepository.save(entity));
    }

    @Transactional
    public void revokePin(UUID tenantId, UUID pinId, boolean guestOnly) throws ThingsboardException {
        SmartOfficePinCodeEntity entity = pinCodeRepository.findByIdAndTenantId(pinId, tenantId)
                .orElseThrow(() -> new ThingsboardException("PIN not found", ThingsboardErrorCode.ITEM_NOT_FOUND));
        if (guestOnly && !PIN_TYPE_GUEST.equals(entity.getPinType())) {
            throw new ThingsboardException("Forbidden: only guest PINs can be revoked via this endpoint",
                    ThingsboardErrorCode.PERMISSION_DENIED);
        }
        entity.setRevoked(true);
        entity.setUpdatedAt(Instant.now());
        pinCodeRepository.save(entity);
    }

    @Transactional
    public ValidatePinResponse validatePin(TenantId tenantId, UUID roomId, UUID deviceId, String rawPin) {
        Instant now = Instant.now();
        long nowMs = now.toEpochMilli();
        FailureState fs = failureByDevice.computeIfAbsent(deviceId, k -> new FailureState());
        if (fs.lockedUntilMs > nowMs) {
            recordAccessAttempt(tenantId.getId(), roomId, deviceId, null, null, false, "LOCKED_BRUTE_FORCE", now);
            return new ValidatePinResponse(false, (short) 0, "NONE", "KEYPAD LOCKED 60s", "Too many attempts", 0, "LOCKED_BRUTE_FORCE");
        }

        short requiredLevel = resolveRequiredLevel(tenantId, roomId);
        List<SmartOfficePinCodeEntity> candidates = pinCodeRepository.findActiveCandidatesForRoom(tenantId.getId(), roomId, now);

        SmartOfficePinCodeEntity matched = candidates.stream()
                .filter(c -> passwordEncoder.matches(rawPin, c.getPinHash()))
                .findFirst()
                .orElse(null);

        if (matched == null) {
            registerFailure(tenantId, deviceId, roomId, fs, nowMs);
            recordAccessAttempt(tenantId.getId(), roomId, deviceId, null, null, false, "INVALID_PIN", now);
            raiseAccessDeniedAlarm(tenantId, deviceId, roomId, "INVALID_PIN");
            return new ValidatePinResponse(false, (short) 0, "NONE", "ACCESS DENIED", "Invalid PIN", 0, "INVALID_PIN");
        }
        if (matched.getMaxUses() != null && matched.getUsedCount() >= matched.getMaxUses()) {
            registerFailure(tenantId, deviceId, roomId, fs, nowMs);
            recordAccessAttempt(tenantId.getId(), roomId, deviceId, matched.getId(), matched.getAccessLevel(), false, "MAX_USES_REACHED", now);
            raiseAccessDeniedAlarm(tenantId, deviceId, roomId, "MAX_USES_REACHED");
            return new ValidatePinResponse(false, matched.getAccessLevel(), matched.getPinType(), "ACCESS DENIED", "PIN Limit Reached", 0, "MAX_USES_REACHED");
        }
        if (matched.getAccessLevel() < requiredLevel) {
            registerFailure(tenantId, deviceId, roomId, fs, nowMs);
            recordAccessAttempt(tenantId.getId(), roomId, deviceId, matched.getId(), matched.getAccessLevel(), false, "INSUFFICIENT_LEVEL", now);
            raiseAccessDeniedAlarm(tenantId, deviceId, roomId, "INSUFFICIENT_LEVEL");
            return new ValidatePinResponse(false, matched.getAccessLevel(), matched.getPinType(), "ACCESS DENIED", "Level Required: " + requiredLevel, 0, "INSUFFICIENT_LEVEL");
        }

        fs.count = 0;
        fs.lockedUntilMs = 0L;
        matched.setUsedCount(matched.getUsedCount() + 1);
        matched.setUpdatedAt(now);
        pinCodeRepository.save(matched);
        recordAccessAttempt(tenantId.getId(), roomId, deviceId, matched.getId(), matched.getAccessLevel(), true, "OK", now);
        return new ValidatePinResponse(true, matched.getAccessLevel(), matched.getPinType(), "ACCESS GRANTED", "Welcome " + matched.getLabel(), 5, "OK");
    }

    private void registerFailure(TenantId tenantId, UUID deviceId, UUID roomId, FailureState fs, long nowMs) {
        fs.count++;
        if (fs.count >= MAX_CONSECUTIVE_FAILURES) {
            fs.lockedUntilMs = nowMs + LOCKOUT_DURATION_MS;
            fs.count = 0;
            raiseAccessDeniedAlarm(tenantId, deviceId, roomId, "BRUTE_FORCE_ATTEMPT");
        }
    }

    public Page<SmartOfficePinAccessLogEntity> listAccessLogs(UUID tenantId, UUID roomId, int page, int size) {
        PageRequest pageable = PageRequest.of(page, Math.min(size, 200));
        if (roomId != null) {
            return pinAccessLogRepository.findByTenantIdAndRoomIdOrderByAttemptedAtDesc(tenantId, roomId, pageable);
        }
        return pinAccessLogRepository.findByTenantIdOrderByAttemptedAtDesc(tenantId, pageable);
    }

    private short resolveRequiredLevel(TenantId tenantId, UUID roomId) {
        try {
            Optional<AttributeKvEntry> entry = attributesService
                    .find(tenantId, new AssetId(roomId), AttributeScope.SERVER_SCOPE, REQUIRED_ACCESS_LEVEL_ATTR)
                    .get();
            if (entry.isPresent() && entry.get().getLongValue().isPresent()) {
                return entry.get().getLongValue().get().shortValue();
            }
            Optional<AttributeKvEntry> zoneEntry = attributesService
                    .find(tenantId, new AssetId(roomId), AttributeScope.SERVER_SCOPE, SmartOfficeRoleService.ZONE_TYPE_ATTR)
                    .get();
            if (zoneEntry.isPresent() && SmartOfficeRoleService.ZONE_SERVER_ROOM.equalsIgnoreCase(zoneEntry.get().getStrValue().orElse(""))) {
                return 3;
            }
        } catch (Exception e) {
            log.warn("Failed to resolve required_access_level for room {}", roomId, e);
        }
        return 0;
    }

    private void recordAccessAttempt(UUID tenantId, UUID roomId, UUID deviceId, UUID pinId,
                                     Short accessLevel, boolean granted, String reason, Instant now) {
        SmartOfficePinAccessLogEntity logEntity = new SmartOfficePinAccessLogEntity();
        logEntity.setId(UUID.randomUUID());
        logEntity.setTenantId(tenantId);
        logEntity.setRoomId(roomId);
        logEntity.setDeviceId(deviceId);
        logEntity.setPinId(pinId);
        logEntity.setAccessLevel(accessLevel);
        logEntity.setGranted(granted);
        logEntity.setReason(reason);
        logEntity.setAttemptedAt(now);
        pinAccessLogRepository.save(logEntity);
    }

    private void raiseAccessDeniedAlarm(TenantId tenantId, UUID deviceId, UUID roomId, String reason) {
        try {
            ObjectNode details = JacksonUtil.newObjectNode();
            details.put("roomId", roomId.toString());
            details.put("reason", reason);
            long nowMs = System.currentTimeMillis();
            AlarmCreateOrUpdateActiveRequest alarmReq = AlarmCreateOrUpdateActiveRequest.builder()
                    .tenantId(tenantId)
                    .type("ACCESS DENIED")
                    .originator(new DeviceId(deviceId))
                    .severity(AlarmSeverity.MAJOR)
                    .startTs(nowMs)
                    .endTs(nowMs)
                    .details(details)
                    .build();
            alarmSubscriptionService.createAlarm(alarmReq);
        } catch (Exception e) {
            log.error("Failed to raise ACCESS DENIED alarm for device {}", deviceId, e);
        }
    }

    private PinDto toDto(SmartOfficePinCodeEntity e) {
        return new PinDto(
                e.getId(), e.getRoomId(), e.getPinLast2(), e.getLabel(), e.getPinType(),
                e.getAccessLevel(), e.getOwnerUserId(), e.getValidFrom(), e.getExpiresAt(),
                e.getMaxUses(), e.getUsedCount(), e.isRevoked(), e.getCreatedAt()
        );
    }
}
