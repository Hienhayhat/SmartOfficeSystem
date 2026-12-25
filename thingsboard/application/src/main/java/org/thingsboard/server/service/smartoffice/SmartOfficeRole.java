// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-License-Identifier: Apache-2.0
package org.thingsboard.server.service.smartoffice;

public enum SmartOfficeRole {
    IT_ADMIN,
    DIRECTOR,
    HR_RECEPTIONIST,
    EMPLOYEE;

    public static SmartOfficeRole fromString(String value) {
        if (value == null || value.isBlank()) {
            return EMPLOYEE;
        }
        return switch (value.trim().toUpperCase()) {
            case "IT_ADMIN", "IT ADMIN", "ADMIN" -> IT_ADMIN;
            case "DIRECTOR", "GIAM_DOC" -> DIRECTOR;
            case "HR_RECEPTIONIST", "HR_RECEPTION", "HR", "RECEPTIONIST", "LE_TAN" -> HR_RECEPTIONIST;
            default -> EMPLOYEE;
        };
    }
}
