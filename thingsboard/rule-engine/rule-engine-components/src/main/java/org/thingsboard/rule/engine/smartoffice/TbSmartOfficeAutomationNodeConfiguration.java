// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-License-Identifier: Apache-2.0
package org.thingsboard.rule.engine.smartoffice;

import lombok.Data;
import org.thingsboard.rule.engine.api.NodeConfiguration;

@Data
public class TbSmartOfficeAutomationNodeConfiguration implements NodeConfiguration<TbSmartOfficeAutomationNodeConfiguration> {

    private double normalTempThreshold;
    private double serverRoomTempThreshold;
    private double criticalTempThreshold;
    private double lightThreshold;
    private double gasThreshold;
    private long inactivityTimeoutSec;
    private long rpcTimeoutMs;

    @Override
    public TbSmartOfficeAutomationNodeConfiguration defaultConfiguration() {
        TbSmartOfficeAutomationNodeConfiguration config = new TbSmartOfficeAutomationNodeConfiguration();
        config.setNormalTempThreshold(30.0);
        config.setServerRoomTempThreshold(24.0);
        config.setCriticalTempThreshold(55.0);
        config.setLightThreshold(300.0);
        config.setGasThreshold(600.0);
        config.setInactivityTimeoutSec(600L);
        config.setRpcTimeoutMs(10_000L);
        return config;
    }
}
