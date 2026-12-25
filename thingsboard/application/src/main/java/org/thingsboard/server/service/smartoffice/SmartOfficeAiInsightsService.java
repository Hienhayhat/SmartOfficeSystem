// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-License-Identifier: Apache-2.0
package org.thingsboard.server.service.smartoffice;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.thingsboard.server.common.data.AttributeScope;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.kv.AttributeKvEntry;
import org.thingsboard.server.common.data.kv.TsKvEntry;
import org.thingsboard.server.common.data.page.PageData;
import org.thingsboard.server.common.data.page.PageLink;
import org.thingsboard.server.dao.attributes.AttributesService;
import org.thingsboard.server.dao.device.DeviceService;
import org.thingsboard.server.dao.model.sql.smartoffice.SmartOfficePinAccessLogEntity;
import org.thingsboard.server.dao.model.sql.smartoffice.SmartOfficePinCodeEntity;
import org.thingsboard.server.dao.sql.smartoffice.SmartOfficeControlAuditLogRepository;
import org.thingsboard.server.dao.sql.smartoffice.SmartOfficePinAccessLogRepository;
import org.thingsboard.server.dao.sql.smartoffice.SmartOfficePinCodeRepository;
import org.thingsboard.server.dao.timeseries.TimeseriesService;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.AiInsightsResponse;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.EnergyForecastDto;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.MaintenanceRiskDto;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.RoomHealthInsightDto;
import org.thingsboard.server.service.smartoffice.SmartOfficeDtos.SecurityAnomalyDto;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Slf4j
@Service
@TbCoreComponent
@RequiredArgsConstructor
public class SmartOfficeAiInsightsService {

    private static final double MAINTENANCE_LIMIT_HOURS = 500.0;
    private static final long VND_PER_KWH = 3000L;

    private final DeviceService deviceService;
    private final AttributesService attributesService;
    private final TimeseriesService timeseriesService;
    private final SmartOfficePinAccessLogRepository pinAccessLogRepository;
    private final SmartOfficePinCodeRepository pinCodeRepository;
    private final SmartOfficeControlAuditLogRepository controlAuditLogRepository;

    public AiInsightsResponse generateInsights(TenantId tenantId) {
        Instant now = Instant.now();
        PageData<Device> devicePage = deviceService.findDevicesByTenantId(tenantId, new PageLink(100, 0));
        List<Device> devices = devicePage != null && devicePage.getData() != null ? devicePage.getData() : List.of();

        List<RoomHealthInsightDto> roomHealthList = new ArrayList<>();
        List<MaintenanceRiskDto> maintenanceList = new ArrayList<>();
        double total7DayKwh = 0.0;
        int idleWasteRooms = 0;
        int anomalyRooms = 0;

        List<String> tsKeys = List.of(
                "temp", "temperature", "hum", "humidity", "gas", "gas_ppm",
                "pir", "light_on", "fan_on", "light_pwm_pct", "fan_runtime_sec", "light_runtime_sec"
        );

        long totalControlSwitches = controlAuditLogRepository
                .findByTenantIdOrderByCreatedAtDesc(tenantId.getId(), PageRequest.of(0, 200))
                .getTotalElements();

        for (Device d : devices) {
            Map<String, TsKvEntry> latestMap = new HashMap<>();
            try {
                for (TsKvEntry e : timeseriesService.findLatest(tenantId, d.getId(), tsKeys).get()) {
                    latestMap.put(e.getKey(), e);
                }
            } catch (Exception ex) {
                log.debug("No latest telemetry for device {}", d.getName());
            }

            boolean critical247 = false;
            double tempThreshold = 30.0;
            try {
                for (AttributeKvEntry attr : attributesService.find(
                        tenantId, d.getId(), AttributeScope.SERVER_SCOPE, List.of("critical_zone_247", "temp_threshold")).get()) {
                    if ("critical_zone_247".equals(attr.getKey())) {
                        critical247 = attr.getBooleanValue().orElse(false);
                    } else if ("temp_threshold".equals(attr.getKey())) {
                        tempThreshold = attr.getDoubleValue().orElse(30.0);
                    }
                }
            } catch (Exception ignored) {
            }

            Double temp = readDouble(latestMap, "temp", "temperature");
            Double gas = readDouble(latestMap, "gas", "gas_ppm");
            Integer pir = readInt(latestMap, "pir");
            boolean lightOn = readBool(latestMap, "light_on");
            boolean fanOn = readBool(latestMap, "fan_on");
            double fanHours = readLong(latestMap, "fan_runtime_sec") / 3600.0;
            double lightHours = readLong(latestMap, "light_runtime_sec") / 3600.0;

            // 1. Early Anomaly Detection & Room Health Score (0-100)
            int score = 100;
            String anomalyMsg = "Môi trường ổn định";
            String status = "HEALTHY";

            if (gas != null && gas >= 1200) {
                score -= 55;
                status = "CRITICAL";
                anomalyMsg = "Cảnh báo sớm: chỉ số khí gas/khói tăng cao (" + Math.round(gas) + " ppm)";
                anomalyRooms++;
            } else if (gas != null && gas >= 700) {
                score -= 25;
                status = "WARNING";
                anomalyMsg = "Phát hiện khí gas tăng nhẹ (" + Math.round(gas) + " ppm) — cần kiểm tra thông gió";
                anomalyRooms++;
            }

            if (temp != null) {
                double earlyWarn = critical247 ? (tempThreshold - 1.5) : (tempThreshold - 2.0);
                if (temp >= tempThreshold) {
                    score -= 40;
                    status = "CRITICAL";
                    anomalyMsg = String.format("Quá nhiệt %.1f°C (ngưỡng %.1f°C)", temp, tempThreshold);
                    anomalyRooms++;
                } else if (temp >= earlyWarn) {
                    score -= 18;
                    if ("HEALTHY".equals(status)) status = "WARNING";
                    anomalyMsg = String.format("Xu hướng tăng nhiệt sớm %.1f°C (tiệm cận ngưỡng %.1f°C)", temp, tempThreshold);
                    anomalyRooms++;
                }
            }

            if (!critical247 && pir != null && pir == 0 && (lightOn || fanOn)) {
                score -= 12;
                idleWasteRooms++;
                if ("HEALTHY".equals(status)) {
                    status = "WARNING";
                    anomalyMsg = "Phòng trống (PIR=0) nhưng thiết bị vẫn đang bật — lãng phí điện";
                }
            }

            roomHealthList.add(new RoomHealthInsightDto(
                    d.getId().getId(),
                    d.getName(),
                    d.getLabel() != null ? d.getLabel() : d.getName(),
                    Math.max(0, score),
                    status,
                    temp,
                    gas,
                    pir,
                    anomalyMsg
            ));

            // 2. Energy contribution (estimated kWh: light ~0.06kW, fan/AC ~0.45kW)
            double deviceKwh = (lightHours * 0.06) + (fanHours * 0.45);
            if (deviceKwh == 0.0 && (lightOn || fanOn)) {
                deviceKwh = (lightOn ? 0.3 : 0.0) + (fanOn ? 2.2 : 0.0);
            }
            total7DayKwh += deviceKwh;

            // 3. Predictive Maintenance (RUL Scoring)
            double runtimeHrs = Math.round((fanHours + lightHours) * 100.0) / 100.0;
            double loadFactor = critical247 ? 1.35 : 1.0;
            double cycleBonus = Math.min(15.0, totalControlSwitches * 0.05);
            int riskPct = (int) Math.min(100, Math.round(((runtimeHrs * loadFactor) / MAINTENANCE_LIMIT_HOURS) * 100.0 + cycleBonus));
            int remainingDays = Math.max(1, (int) Math.round(((100 - riskPct) / 100.0) * 90.0));
            String priority = riskPct >= 75 ? "URGENT" : (riskPct >= 45 ? "SOON" : "OK");
            String rec = switch (priority) {
                case "URGENT" -> "Cần vệ sinh lọc gió/kiểm tra quạt & đèn ngay";
                case "SOON" -> "Lên kế hoạch bảo trì định kỳ trong 2–3 tuần tới";
                default -> "Thiết bị vận hành tốt, chưa cần bảo trì";
            };
            maintenanceList.add(new MaintenanceRiskDto(
                    d.getId().getId(),
                    d.getName(),
                    runtimeHrs,
                    riskPct,
                    remainingDays,
                    priority,
                    rec
            ));
        }

        // 4. Energy Forecast & Recommendation
        double rounded7d = Math.round(total7DayKwh * 100.0) / 100.0;
        double projectedMonth = Math.round((total7DayKwh * (30.0 / 7.0)) * 100.0) / 100.0;
        long projectedCost = Math.round(projectedMonth * VND_PER_KWH);
        String wasteFinding = idleWasteRooms > 0
                ? String.format("Phát hiện %d phòng trống vẫn bật thiết bị. Nên áp dụng lịch tự tắt cuối ngày.", idleWasteRooms)
                : "Không phát hiện lãng phí thiết bị tại các phòng trống. Mức tiêu thụ ổn định.";
        EnergyForecastDto energyForecast = new EnergyForecastDto(
                rounded7d,
                projectedMonth,
                projectedCost,
                wasteFinding,
                "AI Auto-Off 18:00 (Khu chung)",
                "18:00",
                "COMMON"
        );

        // 5. Access Security Anomaly Detection (from smart_office_pin_access_log)
        List<SecurityAnomalyDto> securityAnomalies = detectSecurityAnomalies(tenantId.getId());

        // Sort maintenance by highest risk first
        maintenanceList.sort(Comparator.comparingInt(MaintenanceRiskDto::riskPct).reversed());
        roomHealthList.sort(Comparator.comparingInt(RoomHealthInsightDto::healthScore));

        // 6. Executive Auto-Digest
        List<String> digest = new ArrayList<>();
        digest.add(String.format("Đang giám sát %d thiết bị phần cứng; phát hiện %d điểm cảnh báo sớm môi trường/lãng phí.", devices.size(), anomalyRooms + idleWasteRooms));
        digest.add(String.format("Dự báo điện năng tháng này: %.1f kWh (~%,d VNĐ).", projectedMonth, projectedCost));
        if (!securityAnomalies.isEmpty()) {
            digest.add(String.format("An ninh ra vào: phát hiện %d hành vi bất thường cần Admin/Giám đốc rà soát.", securityAnomalies.size()));
        } else {
            digest.add("An ninh ra vào Keypad ổn định, chưa ghi nhận truy cập ngoài giờ bất thường.");
        }
        long urgentMaint = maintenanceList.stream().filter(m -> "URGENT".equals(m.priority())).count();
        digest.add(urgentMaint > 0
                ? String.format("Bảo trì dự đoán: có %d thiết bị cần kiểm tra/vệ sinh sớm.", urgentMaint)
                : "Bảo trì dự đoán: toàn bộ quạt/đèn đang trong ngưỡng tuổi thọ an toàn.");

        return new AiInsightsResponse(now, digest, roomHealthList, energyForecast, maintenanceList, securityAnomalies);
    }

    private List<SecurityAnomalyDto> detectSecurityAnomalies(UUID tenantId) {
        Map<UUID, String> pinLabels = new HashMap<>();
        for (SmartOfficePinCodeEntity p : pinCodeRepository.findByTenantIdOrderByCreatedAtDesc(tenantId)) {
            pinLabels.put(p.getId(), p.getLabel());
        }

        List<SmartOfficePinAccessLogEntity> logs = pinAccessLogRepository
                .findByTenantIdOrderByAttemptedAtDesc(tenantId, PageRequest.of(0, 150))
                .getContent();

        List<SecurityAnomalyDto> anomalies = new ArrayList<>();
        Map<UUID, Integer> failCounts = new HashMap<>();

        for (SmartOfficePinAccessLogEntity l : logs) {
            String label = l.getPinId() != null ? pinLabels.getOrDefault(l.getPinId(), "Unknown PIN") : "Unknown Keypad Attempt";
            ZonedDateTime localTime = l.getAttemptedAt().atZone(ZoneId.systemDefault());
            int hour = localTime.getHour();

            if (!l.isGranted()) {
                UUID key = l.getDeviceId();
                int count = failCounts.merge(key, 1, Integer::sum);
                if (count == 3) {
                    anomalies.add(new SecurityAnomalyDto(
                            l.getPinId(),
                            label,
                            "HIGH",
                            "Phát hiện nhiều lần nhập sai mã PIN liên tiếp trên thiết bị (" + l.getReason() + ")",
                            l.getAttemptedAt()
                    ));
                }
            } else if ((hour >= 22 || hour < 6) && (l.getAccessLevel() == null || l.getAccessLevel() < 3)) {
                anomalies.add(new SecurityAnomalyDto(
                        l.getPinId(),
                        label,
                        "MEDIUM",
                        String.format("Truy cập ngoài giờ hành chính lúc %02d:%02d bằng PIN cấp %d", hour, localTime.getMinute(), l.getAccessLevel() == null ? 0 : l.getAccessLevel()),
                        l.getAttemptedAt()
                ));
            }
        }
        return anomalies;
    }

    private Double readDouble(Map<String, TsKvEntry> map, String k1, String k2) {
        TsKvEntry e = map.containsKey(k1) ? map.get(k1) : map.get(k2);
        if (e == null) return null;
        if (e.getDoubleValue().isPresent()) return e.getDoubleValue().get();
        if (e.getLongValue().isPresent()) return e.getLongValue().get().doubleValue();
        return null;
    }

    private Integer readInt(Map<String, TsKvEntry> map, String k) {
        TsKvEntry e = map.get(k);
        if (e == null) return null;
        if (e.getLongValue().isPresent()) return e.getLongValue().get().intValue();
        if (e.getDoubleValue().isPresent()) return e.getDoubleValue().get().intValue();
        return null;
    }

    private long readLong(Map<String, TsKvEntry> map, String k) {
        TsKvEntry e = map.get(k);
        if (e == null) return 0L;
        return e.getLongValue().orElseGet(() -> e.getDoubleValue().map(Double::longValue).orElse(0L));
    }

    private boolean readBool(Map<String, TsKvEntry> map, String k) {
        TsKvEntry e = map.get(k);
        return e != null && e.getBooleanValue().orElse(false);
    }
}
