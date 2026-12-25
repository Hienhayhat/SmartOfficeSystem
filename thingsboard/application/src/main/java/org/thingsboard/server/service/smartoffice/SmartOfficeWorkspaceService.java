// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-License-Identifier: Apache-2.0
package org.thingsboard.server.service.smartoffice;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.AttributeScope;
import org.thingsboard.server.common.data.exception.ThingsboardErrorCode;
import org.thingsboard.server.common.data.exception.ThingsboardException;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.kv.AttributeKvEntry;
import org.thingsboard.server.common.data.kv.BaseAttributeKvEntry;
import org.thingsboard.server.common.data.kv.StringDataEntry;
import org.thingsboard.server.dao.attributes.AttributesService;
import org.thingsboard.server.dao.model.sql.smartoffice.SmartOfficePinAccessLogEntity;
import org.thingsboard.server.dao.model.sql.smartoffice.SmartOfficePinCodeEntity;
import org.thingsboard.server.dao.sql.smartoffice.SmartOfficePinAccessLogRepository;
import org.thingsboard.server.dao.sql.smartoffice.SmartOfficePinCodeRepository;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.AttendanceSummaryDto;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.CreateBookingRequest;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.HotDeskDto;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.RoomBookingDto;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@TbCoreComponent
@RequiredArgsConstructor
public class SmartOfficeWorkspaceService {

    private static final String BOOKINGS_ATTR = "smart_office_bookings_json";
    private static final String HOT_DESKS_ATTR = "smart_office_hot_desks_json";
    private static final int TOTAL_HOT_DESKS = 50;
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ISO_LOCAL_DATE.withZone(ZoneId.systemDefault());
    private static final ObjectMapper WORKSPACE_MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private final AttributesService attributesService;
    private final SmartOfficePinAccessLogRepository accessLogRepository;
    private final SmartOfficePinCodeRepository pinCodeRepository;

    // ===================== SMART ROOM BOOKINGS =====================

    public synchronized List<RoomBookingDto> listBookings(TenantId tenantId) {
        return loadJsonList(tenantId, BOOKINGS_ATTR, new TypeReference<>() {});
    }

    public synchronized RoomBookingDto createBooking(SecurityUser user, CreateBookingRequest req) throws ThingsboardException {
        if (!req.endTime().isAfter(req.startTime())) {
            throw new ThingsboardException("endTime must be after startTime", ThingsboardErrorCode.BAD_REQUEST_PARAMS);
        }
        TenantId tenantId = user.getTenantId();
        List<RoomBookingDto> bookings = new ArrayList<>(listBookings(tenantId));

        boolean conflict = bookings.stream()
                .filter(b -> "CONFIRMED".equals(b.status()) && b.roomId().equals(req.roomId()))
                .anyMatch(b -> req.startTime().isBefore(b.endTime()) && req.endTime().isAfter(b.startTime()));
        if (conflict) {
            throw new ThingsboardException("Room is already booked for the selected time slot", ThingsboardErrorCode.BAD_REQUEST_PARAMS);
        }

        RoomBookingDto created = new RoomBookingDto(
                UUID.randomUUID(),
                req.roomId(),
                user.getEmail(),
                req.title().trim(),
                req.startTime(),
                req.endTime(),
                "CONFIRMED",
                Instant.now()
        );
        bookings.add(created);
        saveJsonList(tenantId, BOOKINGS_ATTR, bookings);
        return created;
    }

    public synchronized void cancelBooking(SecurityUser user, UUID bookingId, boolean canCancelAny) throws ThingsboardException {
        TenantId tenantId = user.getTenantId();
        List<RoomBookingDto> bookings = new ArrayList<>(listBookings(tenantId));
        boolean found = false;
        for (int i = 0; i < bookings.size(); i++) {
            RoomBookingDto b = bookings.get(i);
            if (b.id().equals(bookingId)) {
                if (!canCancelAny && !b.organizerEmail().equalsIgnoreCase(user.getEmail())) {
                    throw new ThingsboardException("Forbidden: only organizer or HR/Admin can cancel", ThingsboardErrorCode.PERMISSION_DENIED);
                }
                bookings.set(i, new RoomBookingDto(
                        b.id(), b.roomId(), b.organizerEmail(), b.title(),
                        b.startTime(), b.endTime(), "CANCELLED", b.createdAt()
                ));
                found = true;
                break;
            }
        }
        if (!found) {
            throw new ThingsboardException("Booking not found", ThingsboardErrorCode.ITEM_NOT_FOUND);
        }
        saveJsonList(tenantId, BOOKINGS_ATTR, bookings);
    }

    // ===================== ATTENDANCE SUMMARY =====================

    public List<AttendanceSummaryDto> listAttendance(UUID tenantId) {
        Map<UUID, String> pinLabels = new LinkedHashMap<>();
        for (SmartOfficePinCodeEntity pin : pinCodeRepository.findByTenantIdOrderByCreatedAtDesc(tenantId)) {
            pinLabels.put(pin.getId(), pin.getLabel());
        }

        List<SmartOfficePinAccessLogEntity> logs = accessLogRepository
                .findByTenantIdOrderByAttemptedAtDesc(tenantId, PageRequest.of(0, 500))
                .getContent();

        Map<String, List<SmartOfficePinAccessLogEntity>> grouped = new LinkedHashMap<>();
        for (SmartOfficePinAccessLogEntity l : logs) {
            if (!l.isGranted() || l.getPinId() == null) {
                continue;
            }
            String label = pinLabels.getOrDefault(l.getPinId(), "Staff-" + l.getPinId().toString().substring(0, 6));
            String date = DATE_FMT.format(l.getAttemptedAt());
            grouped.computeIfAbsent(label + "|" + date, k -> new ArrayList<>()).add(l);
        }

        List<AttendanceSummaryDto> result = new ArrayList<>();
        for (Map.Entry<String, List<SmartOfficePinAccessLogEntity>> entry : grouped.entrySet()) {
            String[] parts = entry.getKey().split("\\|", 2);
            List<SmartOfficePinAccessLogEntity> dayLogs = entry.getValue();
            Instant first = dayLogs.stream().map(SmartOfficePinAccessLogEntity::getAttemptedAt).min(Comparator.naturalOrder()).orElse(null);
            Instant last = dayLogs.stream().map(SmartOfficePinAccessLogEntity::getAttemptedAt).max(Comparator.naturalOrder()).orElse(null);
            double hours = (first != null && last != null) ? Math.round((Duration.between(first, last).toMinutes() / 60.0) * 100.0) / 100.0 : 0.0;
            result.add(new AttendanceSummaryDto(parts[0], parts[1], first, last, hours, dayLogs.size()));
        }
        return result;
    }

    // ===================== HOT-DESKING (50 SEATS) =====================

    public synchronized List<HotDeskDto> listHotDesks(TenantId tenantId) {
        Map<String, HotDeskDto> activeMap = loadActiveHotDeskMap(tenantId);
        List<HotDeskDto> seats = new ArrayList<>(TOTAL_HOT_DESKS);
        for (int i = 1; i <= TOTAL_HOT_DESKS; i++) {
            String code = String.format("DESK-%02d", i);
            seats.add(activeMap.getOrDefault(code, new HotDeskDto(code, false, null, null)));
        }
        return seats;
    }

    public synchronized HotDeskDto reserveHotDesk(SecurityUser user, String seatCode, int hours) throws ThingsboardException {
        String normalized = normalizeSeatCode(seatCode);
        TenantId tenantId = user.getTenantId();
        Map<String, HotDeskDto> activeMap = loadActiveHotDeskMap(tenantId);
        HotDeskDto existing = activeMap.get(normalized);
        if (existing != null && existing.occupied() && !existing.reservedByEmail().equalsIgnoreCase(user.getEmail())) {
            throw new ThingsboardException("Seat " + normalized + " is already reserved", ThingsboardErrorCode.BAD_REQUEST_PARAMS);
        }
        HotDeskDto updated = new HotDeskDto(normalized, true, user.getEmail(), Instant.now().plus(Duration.ofHours(hours)));
        activeMap.put(normalized, updated);
        saveJsonList(tenantId, HOT_DESKS_ATTR, new ArrayList<>(activeMap.values()));
        return updated;
    }

    public synchronized void releaseHotDesk(SecurityUser user, String seatCode, boolean canReleaseAny) throws ThingsboardException {
        String normalized = normalizeSeatCode(seatCode);
        TenantId tenantId = user.getTenantId();
        Map<String, HotDeskDto> activeMap = loadActiveHotDeskMap(tenantId);
        HotDeskDto existing = activeMap.get(normalized);
        if (existing == null) {
            return;
        }
        if (!canReleaseAny && !existing.reservedByEmail().equalsIgnoreCase(user.getEmail())) {
            throw new ThingsboardException("Forbidden: only seat owner or Admin/HR can release", ThingsboardErrorCode.PERMISSION_DENIED);
        }
        activeMap.remove(normalized);
        saveJsonList(tenantId, HOT_DESKS_ATTR, new ArrayList<>(activeMap.values()));
    }

    private String normalizeSeatCode(String seatCode) throws ThingsboardException {
        String code = seatCode == null ? "" : seatCode.trim().toUpperCase();
        if (!code.matches("^DESK-(0[1-9]|[1-4]\\d|50)$")) {
            throw new ThingsboardException("seatCode must be DESK-01 through DESK-50", ThingsboardErrorCode.BAD_REQUEST_PARAMS);
        }
        return code;
    }

    private Map<String, HotDeskDto> loadActiveHotDeskMap(TenantId tenantId) {
        Instant now = Instant.now();
        List<HotDeskDto> saved = loadJsonList(tenantId, HOT_DESKS_ATTR, new TypeReference<>() {});
        Map<String, HotDeskDto> map = new LinkedHashMap<>();
        for (HotDeskDto d : saved) {
            if (d.occupied() && d.reservedUntil() != null && d.reservedUntil().isAfter(now)) {
                map.put(d.seatCode(), d);
            }
        }
        return map;
    }

    private <T> List<T> loadJsonList(TenantId tenantId, String key, TypeReference<List<T>> typeRef) {
        try {
            Optional<AttributeKvEntry> entry = attributesService
                    .find(tenantId, tenantId, AttributeScope.SERVER_SCOPE, key)
                    .get();
            if (entry.isPresent() && entry.get().getStrValue().isPresent()) {
                return WORKSPACE_MAPPER.readValue(entry.get().getStrValue().get(), typeRef);
            }
        } catch (Exception e) {
            log.warn("Failed to read attribute {} for tenant {}", key, tenantId, e);
        }
        return new ArrayList<>();
    }

    private void saveJsonList(TenantId tenantId, String key, Object list) throws ThingsboardException {
        try {
            String json = WORKSPACE_MAPPER.writeValueAsString(list);
            BaseAttributeKvEntry kv = new BaseAttributeKvEntry(new StringDataEntry(key, json), System.currentTimeMillis());
            attributesService.save(tenantId, tenantId, AttributeScope.SERVER_SCOPE, List.of(kv)).get();
        } catch (Exception e) {
            throw new ThingsboardException("Failed to save workspace state: " + e.getMessage(), ThingsboardErrorCode.GENERAL);
        }
    }
}
