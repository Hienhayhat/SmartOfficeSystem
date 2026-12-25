// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-License-Identifier: Apache-2.0
package org.thingsboard.server.controller.smartoffice;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.AttributeScope;
import org.thingsboard.server.common.data.Customer;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.exception.ThingsboardErrorCode;
import org.thingsboard.server.common.data.exception.ThingsboardException;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.kv.AttributeKvEntry;
import org.thingsboard.server.common.data.page.PageData;
import org.thingsboard.server.common.data.page.PageLink;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.common.data.security.UserCredentials;
import org.thingsboard.server.controller.BaseController;
import org.thingsboard.server.dao.model.sql.smartoffice.SmartOfficeControlAuditLogEntity;
import org.thingsboard.server.dao.model.sql.smartoffice.SmartOfficePinAccessLogEntity;
import org.thingsboard.server.dao.model.sql.smartoffice.SmartOfficeScheduleEntity;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.smartoffice.SmartOfficeAiInsightsService;
import org.thingsboard.server.service.smartoffice.SmartOfficeControlService;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.AiInsightsResponse;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.AttendanceSummaryDto;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.CreateBookingRequest;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.CreateGuestPinRequest;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.CreatePermanentPinRequest;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.CreateSmartOfficeUserRequest;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.DeviceStatusDto;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.DeviceStatusSummaryDto;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.FloorplanNodeDto;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.HotDeskDto;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.ManualOverrideRequest;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.PinDto;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.PowerConsumptionDto;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.ReserveHotDeskRequest;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.RoomBookingDto;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.RoomControlRequest;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.ScheduleRequest;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.SmartOfficeUserResponse;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.ValidatePinRequest;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.ValidatePinResponse;
import org.thingsboard.server.service.smartoffice.SmartOfficePinService;
import org.thingsboard.server.service.smartoffice.SmartOfficeRole;
import org.thingsboard.server.service.smartoffice.SmartOfficeRoleService;
import org.thingsboard.server.service.smartoffice.SmartOfficeWorkspaceService;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;

@RestController
@TbCoreComponent
@RequiredArgsConstructor
@Tag(name = "smart-office-controller")
@RequestMapping("/api/smart-office/v1")
public class SmartOfficeController extends BaseController {

    private final SmartOfficeRoleService roleService;
    private final SmartOfficePinService pinService;
    private final SmartOfficeControlService controlService;
    private final SmartOfficeWorkspaceService workspaceService;
    private final SmartOfficeAiInsightsService aiInsightsService;
    private final BCryptPasswordEncoder passwordEncoder;

    @Value("${state.defaultInactivityTimeoutInSec:600}")
    private long defaultInactivityTimeoutInSec;

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @GetMapping("/floorplan")
    public List<FloorplanNodeDto> getFloorplan() throws ThingsboardException {
        return controlService.getFloorplan(getCurrentUser().getTenantId());
    }

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @PostMapping("/rooms/{roomId}/control")
    public JsonNode controlRoomDevice(@PathVariable("roomId") UUID roomId,
                                      @Valid @RequestBody RoomControlRequest request) throws ThingsboardException {
        SecurityUser user = getCurrentUser();
        roleService.requireRoomControlPermission(user, roomId);
        return controlService.controlRoomDevice(user, roomId, request);
    }

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @PutMapping("/rooms/{roomId}/manual-override")
    public Map<String, Object> setManualOverride(@PathVariable("roomId") UUID roomId,
                                                 @Valid @RequestBody ManualOverrideRequest request) throws ThingsboardException {
        SecurityUser user = getCurrentUser();
        roleService.requireRoomControlPermission(user, roomId);
        return controlService.setManualOverride(user, roomId, request);
    }

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @PostMapping("/emergency/unlock-all")
    public Map<String, Object> emergencyUnlockAll() throws ThingsboardException {
        SecurityUser user = getCurrentUser();
        roleService.requireRole(user, SmartOfficeRole.IT_ADMIN);
        int unlocked = controlService.emergencyUnlockAll(user);
        return Map.of("unlockedRooms", unlocked);
    }

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @GetMapping("/pins")
    public List<PinDto> listPins() throws ThingsboardException {
        SecurityUser user = getCurrentUser();
        roleService.requireRole(user, SmartOfficeRole.IT_ADMIN);
        return pinService.listPins(user.getTenantId().getId());
    }

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @PostMapping("/pins")
    public PinDto createPermanentPin(@Valid @RequestBody CreatePermanentPinRequest request) throws ThingsboardException {
        SecurityUser user = getCurrentUser();
        roleService.requireRole(user, SmartOfficeRole.IT_ADMIN);
        return pinService.createPermanentPin(user, request);
    }

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @DeleteMapping("/pins/{pinId}")
    public void revokePin(@PathVariable("pinId") UUID pinId) throws ThingsboardException {
        SecurityUser user = getCurrentUser();
        roleService.requireRole(user, SmartOfficeRole.IT_ADMIN);
        pinService.revokePin(user.getTenantId().getId(), pinId, false);
    }

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @PostMapping("/pins/guest")
    public PinDto createGuestPin(@Valid @RequestBody CreateGuestPinRequest request) throws ThingsboardException {
        SecurityUser user = getCurrentUser();
        roleService.requireRole(user, SmartOfficeRole.IT_ADMIN, SmartOfficeRole.HR_RECEPTIONIST);
        return pinService.createGuestPin(user, request);
    }

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @DeleteMapping("/pins/guest/{pinId}")
    public void revokeGuestPin(@PathVariable("pinId") UUID pinId) throws ThingsboardException {
        SecurityUser user = getCurrentUser();
        roleService.requireRole(user, SmartOfficeRole.IT_ADMIN, SmartOfficeRole.HR_RECEPTIONIST);
        pinService.revokePin(user.getTenantId().getId(), pinId, true);
    }

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @GetMapping("/pins/logs")
    public PageData<SmartOfficePinAccessLogEntity> listPinLogs(
            @RequestParam(value = "roomId", required = false) UUID roomId,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "50") int size) throws ThingsboardException {
        SecurityUser user = getCurrentUser();
        roleService.requireRole(user, SmartOfficeRole.IT_ADMIN, SmartOfficeRole.DIRECTOR, SmartOfficeRole.HR_RECEPTIONIST);
        Page<SmartOfficePinAccessLogEntity> result = pinService.listAccessLogs(user.getTenantId().getId(), roomId, page, size);
        return new PageData<>(result.getContent(), result.getTotalPages(), result.getTotalElements(), result.hasNext());
    }

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @PostMapping("/pins/validate")
    public ValidatePinResponse validatePin(@Valid @RequestBody ValidatePinRequest request) throws ThingsboardException {
        SecurityUser user = getCurrentUser();
        roleService.requireRole(user, SmartOfficeRole.IT_ADMIN);
        return pinService.validatePin(user.getTenantId(), request.roomId(), request.deviceId(), request.pin());
    }

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @GetMapping("/schedules")
    public List<SmartOfficeScheduleEntity> listSchedules() throws ThingsboardException {
        SecurityUser user = getCurrentUser();
        roleService.requireRole(user, SmartOfficeRole.IT_ADMIN, SmartOfficeRole.DIRECTOR, SmartOfficeRole.HR_RECEPTIONIST);
        return controlService.listSchedules(user.getTenantId().getId());
    }

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @PostMapping("/schedules")
    public SmartOfficeScheduleEntity createSchedule(@Valid @RequestBody ScheduleRequest request) throws ThingsboardException {
        SecurityUser user = getCurrentUser();
        roleService.requireRole(user, SmartOfficeRole.IT_ADMIN, SmartOfficeRole.HR_RECEPTIONIST);
        return controlService.createSchedule(user, request);
    }

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @PutMapping("/schedules/{scheduleId}")
    public SmartOfficeScheduleEntity updateSchedule(@PathVariable("scheduleId") UUID scheduleId,
                                                    @Valid @RequestBody ScheduleRequest request) throws ThingsboardException {
        SecurityUser user = getCurrentUser();
        roleService.requireRole(user, SmartOfficeRole.IT_ADMIN, SmartOfficeRole.HR_RECEPTIONIST);
        return controlService.updateSchedule(user.getTenantId().getId(), scheduleId, request);
    }

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @DeleteMapping("/schedules/{scheduleId}")
    public void deleteSchedule(@PathVariable("scheduleId") UUID scheduleId) throws ThingsboardException {
        SecurityUser user = getCurrentUser();
        roleService.requireRole(user, SmartOfficeRole.IT_ADMIN, SmartOfficeRole.HR_RECEPTIONIST);
        controlService.deleteSchedule(user.getTenantId().getId(), scheduleId);
    }

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @GetMapping("/reports/power-consumption")
    public List<PowerConsumptionDto> getPowerConsumption(
            @RequestParam("startTs") long startTs,
            @RequestParam("endTs") long endTs) throws ThingsboardException {
        SecurityUser user = getCurrentUser();
        roleService.requireRole(user, SmartOfficeRole.IT_ADMIN, SmartOfficeRole.DIRECTOR);
        return controlService.estimatePowerConsumption(user.getTenantId(), startTs, endTs);
    }

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @GetMapping("/reports/export")
    public ResponseEntity<byte[]> exportReport(
            @RequestParam("startTs") long startTs,
            @RequestParam("endTs") long endTs) throws ThingsboardException {
        SecurityUser user = getCurrentUser();
        roleService.requireRole(user, SmartOfficeRole.IT_ADMIN, SmartOfficeRole.DIRECTOR);
        String csv = controlService.exportPowerReportCsv(user.getTenantId(), startTs, endTs);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=smart-office-power-report.csv")
                .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                .body(csv.getBytes(StandardCharsets.UTF_8));
    }

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @GetMapping("/audit-logs/controls")
    public PageData<SmartOfficeControlAuditLogEntity> listControlAuditLogs(
            @RequestParam(value = "roomId", required = false) UUID roomId,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "50") int size) throws ThingsboardException {
        SecurityUser user = getCurrentUser();
        roleService.requireRole(user, SmartOfficeRole.IT_ADMIN, SmartOfficeRole.DIRECTOR, SmartOfficeRole.HR_RECEPTIONIST);
        Page<SmartOfficeControlAuditLogEntity> result = controlService.listControlAuditLogs(user.getTenantId().getId(), roomId, page, size);
        return new PageData<>(result.getContent(), result.getTotalPages(), result.getTotalElements(), result.hasNext());
    }

    // ===================== ADMIN USER MANAGEMENT =====================

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN')")
    @PostMapping("/admin/users")
    public ResponseEntity<SmartOfficeUserResponse> createSmartOfficeUser(
            @Valid @RequestBody CreateSmartOfficeUserRequest request) throws ThingsboardException {
        SecurityUser currentUser = getCurrentUser();
        TenantId tenantId = currentUser.getTenantId();

        String normalizedRole = "HR_RECEPTIONIST".equalsIgnoreCase(request.role()) ? "HR_RECEPTION" : request.role().toUpperCase();
        boolean isItAdmin = "IT_ADMIN".equals(normalizedRole);

        User user = new User();
        user.setTenantId(tenantId);
        user.setEmail(request.email().trim().toLowerCase());
        user.setFirstName(request.firstName());
        user.setLastName(request.lastName());

        if (isItAdmin) {
            user.setAuthority(Authority.TENANT_ADMIN);
            user.setCustomerId(new CustomerId(TenantId.SYS_TENANT_ID.getId()));
        } else {
            user.setAuthority(Authority.CUSTOMER_USER);
            CustomerId customerId = resolveOrCreateSmartOfficeCustomer(tenantId, request.customerId());
            user.setCustomerId(customerId);
        }

        ObjectNode additionalInfo = JacksonUtil.newObjectNode();
        additionalInfo.put("role", normalizedRole);
        additionalInfo.put("smartOfficeRole", "HR_RECEPTION".equals(normalizedRole) ? "HR_RECEPTIONIST" : normalizedRole);
        user.setAdditionalInfo(additionalInfo);

        User savedUser = userService.saveUser(tenantId, user);
        UserCredentials creds = userService.findUserCredentialsByUserId(tenantId, savedUser.getId());
        if (creds != null) {
            creds.setPassword(passwordEncoder.encode(request.password()));
            creds.setEnabled(true);
            creds.setActivateToken(null);
            userService.replaceUserCredentials(tenantId, creds);
        }

        SmartOfficeUserResponse body = toUserResponse(savedUser);
        return ResponseEntity.status(HttpStatus.CREATED).body(body);
    }

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN')")
    @GetMapping("/admin/users")
    public List<SmartOfficeUserResponse> listSmartOfficeUsers() throws ThingsboardException {
        TenantId tenantId = getCurrentUser().getTenantId();
        PageData<User> page = userService.findUsersByTenantId(tenantId, new PageLink(200, 0));
        List<SmartOfficeUserResponse> result = new ArrayList<>();
        if (page != null && page.getData() != null) {
            for (User u : page.getData()) {
                result.add(toUserResponse(u));
            }
        }
        return result;
    }

    private CustomerId resolveOrCreateSmartOfficeCustomer(TenantId tenantId, UUID requestedCustomerId) {
        if (requestedCustomerId != null) {
            Customer existing = customerService.findCustomerById(tenantId, new CustomerId(requestedCustomerId));
            if (existing != null) {
                return existing.getId();
            }
        }
        Optional<Customer> smartOfficeCustomer = customerService.findCustomerByTenantIdAndTitle(tenantId, "Smart Office Staff");
        if (smartOfficeCustomer.isPresent()) {
            return smartOfficeCustomer.get().getId();
        }
        Customer created = new Customer();
        created.setTenantId(tenantId);
        created.setTitle("Smart Office Staff");
        return customerService.saveCustomer(created).getId();
    }

    private SmartOfficeUserResponse toUserResponse(User u) {
        String role = u.getAuthority() == Authority.TENANT_ADMIN ? "IT_ADMIN" : "EMPLOYEE";
        JsonNode info = u.getAdditionalInfo();
        if (info != null) {
            if (info.hasNonNull("role")) {
                role = info.get("role").asText();
            } else if (info.hasNonNull("smartOfficeRole")) {
                role = info.get("smartOfficeRole").asText();
            }
        }
        UUID custId = (u.getCustomerId() != null && !u.getCustomerId().isNullUid()) ? u.getCustomerId().getId() : null;
        return new SmartOfficeUserResponse(
                u.getId().getId(),
                u.getEmail(),
                u.getFirstName(),
                u.getLastName(),
                role,
                u.getAuthority().name(),
                custId,
                u.getCreatedTime()
        );
    }

    // ===================== HARDWARE DEVICE STATUS =====================

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @GetMapping("/devices/status")
    public DeviceStatusSummaryDto getAllDevicesStatus() throws ThingsboardException {
        TenantId tenantId = getCurrentUser().getTenantId();
        PageData<Device> page = deviceService.findDevicesByTenantId(tenantId, new PageLink(200, 0));
        List<DeviceStatusDto> statuses = new ArrayList<>();
        int onlineCount = 0;
        if (page != null && page.getData() != null) {
            for (Device d : page.getData()) {
                DeviceStatusDto dto = buildDeviceStatus(tenantId, d);
                if (dto.online()) {
                    onlineCount++;
                }
                statuses.add(dto);
            }
        }
        int total = statuses.size();
        return new DeviceStatusSummaryDto(total, onlineCount, total - onlineCount, statuses);
    }

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @GetMapping("/devices/{deviceId}/status")
    public DeviceStatusDto getSingleDeviceStatus(@PathVariable("deviceId") UUID deviceId) throws ThingsboardException {
        TenantId tenantId = getCurrentUser().getTenantId();
        Device device = deviceService.findDeviceById(tenantId, new DeviceId(deviceId));
        if (device == null) {
            throw new ThingsboardException("Device not found", ThingsboardErrorCode.ITEM_NOT_FOUND);
        }
        return buildDeviceStatus(tenantId, device);
    }

    private DeviceStatusDto buildDeviceStatus(TenantId tenantId, Device device) {
        List<String> keys = List.of("active", "lastActivityTime", "lastConnectTime", "lastDisconnectTime", "inactivityTimeout");
        boolean active = false;
        Long lastActivityTime = null;
        Long lastConnectTime = null;
        Long lastDisconnectTime = null;
        Long inactivityTimeout = defaultInactivityTimeoutInSec * 1000L;

        try {
            List<AttributeKvEntry> entries = attributesService.find(tenantId, device.getId(), AttributeScope.SERVER_SCOPE, keys).get();
            for (AttributeKvEntry entry : entries) {
                switch (entry.getKey()) {
                    case "active" -> active = entry.getBooleanValue().orElse(false);
                    case "lastActivityTime" -> lastActivityTime = entry.getLongValue().orElse(null);
                    case "lastConnectTime" -> lastConnectTime = entry.getLongValue().orElse(null);
                    case "lastDisconnectTime" -> lastDisconnectTime = entry.getLongValue().orElse(null);
                    case "inactivityTimeout" -> inactivityTimeout = entry.getLongValue().orElse(inactivityTimeout);
                    default -> {}
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException ignored) {
        }

        long now = System.currentTimeMillis();
        Long secondsSinceLastSeen = lastActivityTime != null ? Math.max(0L, (now - lastActivityTime) / 1000L) : null;
        boolean isOnline = active && (lastActivityTime == null || (now - lastActivityTime) <= inactivityTimeout);

        return new DeviceStatusDto(
                device.getId().getId(),
                device.getName(),
                device.getLabel(),
                isOnline,
                isOnline ? "ONLINE" : "OFFLINE",
                lastActivityTime,
                lastConnectTime,
                lastDisconnectTime,
                inactivityTimeout,
                secondsSinceLastSeen
        );
    }

    // ===================== ROOM BOOKINGS, ATTENDANCE & HOT-DESKING =====================

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @GetMapping("/bookings")
    public List<RoomBookingDto> listBookings() throws ThingsboardException {
        return workspaceService.listBookings(getCurrentUser().getTenantId());
    }

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @PostMapping("/bookings")
    public ResponseEntity<RoomBookingDto> createBooking(@Valid @RequestBody CreateBookingRequest request) throws ThingsboardException {
        return ResponseEntity.status(HttpStatus.CREATED).body(workspaceService.createBooking(getCurrentUser(), request));
    }

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @DeleteMapping("/bookings/{bookingId}")
    public void cancelBooking(@PathVariable("bookingId") UUID bookingId) throws ThingsboardException {
        SecurityUser user = getCurrentUser();
        SmartOfficeRole role = roleService.resolveRole(user);
        boolean canCancelAny = (role == SmartOfficeRole.IT_ADMIN || role == SmartOfficeRole.HR_RECEPTIONIST);
        workspaceService.cancelBooking(user, bookingId, canCancelAny);
    }

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @GetMapping("/attendance")
    public List<AttendanceSummaryDto> listAttendance() throws ThingsboardException {
        SecurityUser user = getCurrentUser();
        roleService.requireRole(user, SmartOfficeRole.IT_ADMIN, SmartOfficeRole.DIRECTOR, SmartOfficeRole.HR_RECEPTIONIST);
        return workspaceService.listAttendance(user.getTenantId().getId());
    }

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @GetMapping("/hot-desks")
    public List<HotDeskDto> listHotDesks() throws ThingsboardException {
        return workspaceService.listHotDesks(getCurrentUser().getTenantId());
    }

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @PostMapping("/hot-desks/{seatCode}/reserve")
    public HotDeskDto reserveHotDesk(@PathVariable("seatCode") String seatCode,
                                     @RequestBody(required = false) ReserveHotDeskRequest request) throws ThingsboardException {
        int hours = (request != null && request.hours() != null) ? request.hours() : 4;
        return workspaceService.reserveHotDesk(getCurrentUser(), seatCode, hours);
    }

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @DeleteMapping("/hot-desks/{seatCode}")
    public void releaseHotDesk(@PathVariable("seatCode") String seatCode) throws ThingsboardException {
        SecurityUser user = getCurrentUser();
        SmartOfficeRole role = roleService.resolveRole(user);
        boolean canReleaseAny = (role == SmartOfficeRole.IT_ADMIN || role == SmartOfficeRole.HR_RECEPTIONIST);
        workspaceService.releaseHotDesk(user, seatCode, canReleaseAny);
    }

    // ===================== AI INSIGHTS ENGINE =====================

    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @GetMapping("/ai/insights")
    public AiInsightsResponse getAiInsights() throws ThingsboardException {
        return aiInsightsService.generateInsights(getCurrentUser().getTenantId());
    }
}
