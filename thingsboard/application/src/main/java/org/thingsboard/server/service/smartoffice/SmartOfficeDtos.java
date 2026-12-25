// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-License-Identifier: Apache-2.0
package org.thingsboard.server.service.smartoffice;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class SmartOfficeDtos {

    private SmartOfficeDtos() {}

    public record PinDto(
            UUID id,
            UUID roomId,
            String pinLast2,
            String label,
            String pinType,
            short accessLevel,
            UUID ownerUserId,
            Instant validFrom,
            Instant expiresAt,
            Integer maxUses,
            int usedCount,
            boolean revoked,
            Instant createdAt
    ) {}

    public record CreatePermanentPinRequest(
            @NotBlank @Pattern(regexp = "\\d{4,10}", message = "PIN must be 4 to 10 digits") String pin,
            @NotBlank String label,
            @Min(1) @Max(3) short accessLevel,
            UUID roomId,
            UUID ownerUserId
    ) {}

    public record CreateGuestPinRequest(
            @NotBlank @Pattern(regexp = "\\d{4,10}", message = "PIN must be 4 to 10 digits") String pin,
            @NotBlank String label,
            UUID roomId,
            Instant validFrom,
            @NotNull Instant expiresAt,
            @Min(1) Integer maxUses
    ) {}

    public record ValidatePinRequest(
            @NotNull UUID roomId,
            @NotNull UUID deviceId,
            @NotBlank String pin
    ) {}

    public record ValidatePinResponse(
            boolean granted,
            short accessLevel,
            String pinType,
            String lcdLine3,
            String lcdLine4,
            int unlockSec,
            String reason
    ) {}

    public record RoomControlRequest(
            @NotBlank @Pattern(regexp = "setLight|setFan|setDoorLock|unlockDoor|emergencyUnlock|setScene|setManualOverride") String method,
            @NotNull JsonNode params
    ) {}

    public record ManualOverrideRequest(
            boolean enabled,
            @Min(1) @Max(240) Integer durationMinutes
    ) {}

    public record ScheduleRequest(
            @NotBlank String name,
            @NotBlank String targetZoneType,
            @NotBlank @Pattern(regexp = "^([01]\\d|2[0-3]):[0-5]\\d$", message = "HH:mm format required") String cronHhmm,
            @NotBlank @Pattern(regexp = "setLight|setFan|setDoorLock") String commandMethod,
            @NotNull JsonNode commandParams,
            boolean enabled
    ) {}

    public record FloorplanNodeDto(
            UUID id,
            String entityType,
            String name,
            String type,
            String label,
            Map<String, Object> attributes,
            List<FloorplanNodeDto> children
    ) {}

    public record PowerConsumptionDto(
            UUID roomId,
            String roomName,
            double estimatedKwh,
            double lightHours,
            double fanHours
    ) {}

    public record CreateSmartOfficeUserRequest(
            @NotBlank String email,
            @NotBlank String password,
            String firstName,
            String lastName,
            @NotBlank @Pattern(regexp = "IT_ADMIN|DIRECTOR|HR_RECEPTION|HR_RECEPTIONIST|EMPLOYEE") String role,
            UUID customerId
    ) {}

    public record SmartOfficeUserResponse(
            UUID id,
            String email,
            String firstName,
            String lastName,
            String role,
            String authority,
            UUID customerId,
            long createdTime
    ) {}

    public record DeviceStatusDto(
            UUID deviceId,
            String name,
            String label,
            boolean online,
            String status,
            Long lastActivityTime,
            Long lastConnectTime,
            Long lastDisconnectTime,
            Long inactivityTimeout,
            Long secondsSinceLastSeen
    ) {}

    public record DeviceStatusSummaryDto(
            int total,
            int online,
            int offline,
            List<DeviceStatusDto> devices
    ) {}

    public record CreateBookingRequest(
            @NotNull UUID roomId,
            @NotBlank String title,
            @NotNull Instant startTime,
            @NotNull Instant endTime
    ) {}

    public record RoomBookingDto(
            UUID id,
            UUID roomId,
            String organizerEmail,
            String title,
            Instant startTime,
            Instant endTime,
            String status,
            Instant createdAt
    ) {}

    public record AttendanceSummaryDto(
            String label,
            String date,
            Instant firstCheckIn,
            Instant lastCheckOut,
            double workedHours,
            int totalCheckIns
    ) {}

    public record HotDeskDto(
            String seatCode,
            boolean occupied,
            String reservedByEmail,
            Instant reservedUntil
    ) {}

    public record ReserveHotDeskRequest(
            @Min(1) @Max(12) Integer hours
    ) {}

    public record RoomHealthInsightDto(
            UUID deviceId,
            String deviceName,
            String roomLabel,
            int healthScore,
            String status,
            Double latestTemp,
            Double latestGas,
            Integer latestPir,
            String anomalyMessage
    ) {}

    public record EnergyForecastDto(
            double estimated7DayKwh,
            double projectedMonthlyKwh,
            long projectedMonthlyCostVnd,
            String wasteFinding,
            String recommendedScheduleName,
            String recommendedCronHhmm,
            String recommendedZoneType
    ) {}

    public record MaintenanceRiskDto(
            UUID deviceId,
            String deviceName,
            double runtimeHours,
            int riskPct,
            int remainingDays,
            String priority,
            String recommendation
    ) {}

    public record SecurityAnomalyDto(
            UUID pinId,
            String label,
            String severity,
            String reason,
            Instant detectedAt
    ) {}

    public record AiInsightsResponse(
            Instant generatedAt,
            List<String> executiveDigest,
            List<RoomHealthInsightDto> roomHealth,
            EnergyForecastDto energyForecast,
            List<MaintenanceRiskDto> maintenanceRisks,
            List<SecurityAnomalyDto> securityAnomalies
    ) {}
}
