# ThingsBoard Architecture Map — Smart Office IoT Reference

> Tài liệu chuẩn đối chiếu kiến trúc cho hệ thống **Smart Office IoT** tùy biến trên codebase ThingsBoard tại `D:\Thingsboard\thingsboard`.  
> Mọi đường dẫn file, package, class, interface, endpoint và MQTT topic dưới đây đều được trích xuất trực tiếp từ mã nguồn hiện tại (chưa chỉnh sửa code).

---

## 0. Tổng quan cây thư mục `D:\Thingsboard`

```text
D:\Thingsboard
├── .agent/
│   ├── rules/smart-office.md
│   └── skills/
├── docs/
│   └── architecture-map.md
└── thingsboard/
    ├── application/                # Spring Boot core monolith/node, REST Controllers, Actor System, Security, Queue Consumers
    ├── common/
    │   ├── actor/                  # TbActorSystem, TbActor, TbActorMsg
    │   ├── cache/                  # TbTransactionalCache (Caffeine / Redis)
    │   ├── dao-api/                # Service interfaces (AssetService, DeviceService, AlarmService, RuleChainService, UserService, ...)
    │   ├── data/                   # Domain models, IDs, enums (MqttTopics, Resource, Operation, Authority, Alarm, RuleChain, ...)
    │   ├── message/                # TbMsg, TbRuleEngineActorMsg, RPC actor msgs
    │   ├── proto/                  # queue.proto, transport.proto, JsonConverter, ProtoConverter, ProtoUtils
    │   ├── queue/                  # TbQueueProducer/Consumer, TbRuleEngineProducerService
    │   └── transport/
    │       ├── transport-api/      # TransportService, DefaultTransportService, SessionMsgListener, TransportContext
    │       ├── mqtt/               # MqttTransportService, MqttTransportHandler, adaptors, session
    │       ├── http/               # DeviceApiController
    │       ├── coap/               # CoapTransportResource
    │       ├── lwm2m/
    │       └── snmp/
    ├── dao/                        # DAO Service impls, Jpa*Dao, Spring Data Repositories, JPA Entities
    ├── edqs/                       # Entity Data Query Service
    ├── integration/                # External integrations (kafka, mqtt, http, ...)
    ├── migrator/                   # DB schema & data upgrade
    ├── msa/                        # Microservices packaging (tb-node, transport, js-executor, web-ui, ...)
    ├── netty-mqtt/                 # MqttClient (MQTT client library; server transport dùng Netty codec trực tiếp)
    ├── rest-client/                # Java REST client
    ├── rule-engine/
    │   ├── rule-engine-api/        # TbNode, @RuleNode, TbContext, RuleEngine*Service, ScriptEngine
    │   └── rule-engine-components/ # Built-in Rule Nodes (filter, transform, action, rpc, telemetry, profile, flow)
    ├── transport/                  # Standalone transport microservices (mqtt, http, coap, lwm2m, snmp)
    └── ui-ngx/                     # Angular frontend
```

---

## 1. Luồng lõi (1): MQTT Transport (`v1/devices/me/*`)

### Sơ đồ luồng tổng quát

```mermaid
flowchart LR
  ESP32["ESP32 / Wokwi MQTT Client"] -->|"CONNECT / PUBLISH / SUBSCRIBE"| Netty["Netty Pipeline: MqttDecoder -> MqttEncoder -> MqttTransportHandler"]
  Netty -->|"JsonMqttAdaptor / ProtoMqttAdaptor"| TS["DefaultTransportService"]
  TS -->|"Auth / Metadata (Request-Reply)"| CoreAPI["TbCoreTransportApiService -> DefaultTransportApiService"]
  TS -->|"Telemetry / Client Attr / Server RPC"| REQueue["TbRuleEngineProducerService -> TB_RULE_ENGINE"]
  TS -->|"Session / Sub / GetAttr / RpcResp"| CoreQueue["DefaultTbCoreConsumerService -> DeviceActorMessageProcessor"]
  CoreQueue -->|"Downlink ToTransportMsg"| TS
  TS -->|"SessionMsgListener"| Netty
```

### 1.1 Entrypoint, Netty Server & Pipeline
| Thành phần | Module | Package & Class | Đường dẫn file |
|---|---|---|---|
| Microservice Bootstrap | `transport/mqtt` | `org.thingsboard.server.mqtt.ThingsboardMqttTransportApplication` | `thingsboard/transport/mqtt/src/main/java/org/thingsboard/server/mqtt/ThingsboardMqttTransportApplication.java` |
| Netty Server Service | `common/transport/mqtt` | `org.thingsboard.server.transport.mqtt.MqttTransportService` (`implements TbTransportService`) | `thingsboard/common/transport/mqtt/src/main/java/org/thingsboard/server/transport/mqtt/MqttTransportService.java` |
| Transport Context | `common/transport/mqtt` | `org.thingsboard.server.transport.mqtt.MqttTransportContext` (`extends TransportContext`) | `thingsboard/common/transport/mqtt/src/main/java/org/thingsboard/server/transport/mqtt/MqttTransportContext.java` |
| Base Transport Context | `common/transport/transport-api` | `org.thingsboard.server.common.transport.TransportContext` | `thingsboard/common/transport/transport-api/src/main/java/org/thingsboard/server/common/transport/TransportContext.java` |
| Channel Initializer | `common/transport/mqtt` | `org.thingsboard.server.transport.mqtt.MqttTransportServerInitializer` (`extends ChannelInitializer<SocketChannel>`) | `thingsboard/common/transport/mqtt/src/main/java/org/thingsboard/server/transport/mqtt/MqttTransportServerInitializer.java` |
| Netty Inbound Handler | `common/transport/mqtt` | `org.thingsboard.server.transport.mqtt.MqttTransportHandler` (`implements SessionMsgListener`) | `thingsboard/common/transport/mqtt/src/main/java/org/thingsboard/server/transport/mqtt/MqttTransportHandler.java` |

- Pipeline trong `MqttTransportServerInitializer.initChannel`: optional `HAProxyMessageDecoder` + `ProxyIpFilter`/`IpFilter`, optional `SslHandler`, `io.netty.handler.codec.mqtt.MqttDecoder`, `io.netty.handler.codec.mqtt.MqttEncoder.INSTANCE`, `MqttTransportHandler`.

### 1.2 Topic Constants (`v1/devices/me/*`) & Topic Matching
- **File:** `thingsboard/common/data/src/main/java/org/thingsboard/server/common/data/device/profile/MqttTopics.java`
- **Class:** `org.thingsboard.server.common.data.device.profile.MqttTopics`
  - `BASE_DEVICE_API_TOPIC = "v1/devices/me"`
  - `DEVICE_TELEMETRY_TOPIC = "v1/devices/me/telemetry"`
  - `DEVICE_ATTRIBUTES_TOPIC = "v1/devices/me/attributes"`
  - `DEVICE_ATTRIBUTES_REQUEST_TOPIC_PREFIX = "v1/devices/me/attributes/request/"`
  - `DEVICE_ATTRIBUTES_RESPONSE_TOPIC_PREFIX = "v1/devices/me/attributes/response/"`
  - `DEVICE_ATTRIBUTES_RESPONSES_TOPIC = "v1/devices/me/attributes/response/+"`
  - `DEVICE_RPC_REQUESTS_TOPIC = "v1/devices/me/rpc/request/"`
  - `DEVICE_RPC_REQUESTS_SUB_TOPIC = "v1/devices/me/rpc/request/+"`
  - `DEVICE_RPC_RESPONSE_TOPIC = "v1/devices/me/rpc/response/"`
  - `DEVICE_RPC_RESPONSE_SUB_TOPIC = "v1/devices/me/rpc/response/+"`
  - `DEVICE_CLAIM_TOPIC = "v1/devices/me/claim"`
- **Topic Matching & Type:**
  - `org.thingsboard.server.transport.mqtt.TopicType` (`V1`, `V2`, `V2_JSON`, `V2_PROTO`) — `thingsboard/common/transport/mqtt/src/main/java/org/thingsboard/server/transport/mqtt/TopicType.java`
  - `org.thingsboard.server.transport.mqtt.util.MqttTopicFilterFactory` (`EqualsTopicFilter`, `RegexTopicFilter`, `AlwaysTrueTopicFilter`) — `thingsboard/common/transport/mqtt/src/main/java/org/thingsboard/server/transport/mqtt/util/MqttTopicFilterFactory.java`
  - `org.thingsboard.server.transport.mqtt.session.MqttTopicMatcher` — `thingsboard/common/transport/mqtt/src/main/java/org/thingsboard/server/transport/mqtt/session/MqttTopicMatcher.java`

### 1.3 Session Handling & Payload Adaptors
| Thành phần | Package & Class | Đường dẫn file |
|---|---|---|
| Session Context Interface | `org.thingsboard.server.common.transport.session.SessionContext` | `thingsboard/common/transport/transport-api/src/main/java/org/thingsboard/server/common/transport/session/SessionContext.java` |
| Device Aware Context | `org.thingsboard.server.common.transport.session.DeviceAwareSessionContext` | `thingsboard/common/transport/transport-api/src/main/java/org/thingsboard/server/common/transport/session/DeviceAwareSessionContext.java` |
| MQTT Device Context | `org.thingsboard.server.transport.mqtt.session.MqttDeviceAwareSessionContext` | `thingsboard/common/transport/mqtt/src/main/java/org/thingsboard/server/transport/mqtt/session/MqttDeviceAwareSessionContext.java` |
| Device Session Context | `org.thingsboard.server.transport.mqtt.session.DeviceSessionCtx` | `thingsboard/common/transport/mqtt/src/main/java/org/thingsboard/server/transport/mqtt/session/DeviceSessionCtx.java` |
| Session Info Creator | `org.thingsboard.server.common.transport.auth.SessionInfoCreator` | `thingsboard/common/transport/transport-api/src/main/java/org/thingsboard/server/common/transport/auth/SessionInfoCreator.java` |
| Session Metadata | `org.thingsboard.server.common.transport.service.SessionMetaData` | `thingsboard/common/transport/transport-api/src/main/java/org/thingsboard/server/common/transport/service/SessionMetaData.java` |
| Adaptor Interface | `org.thingsboard.server.transport.mqtt.adaptors.MqttTransportAdaptor` | `thingsboard/common/transport/mqtt/src/main/java/org/thingsboard/server/transport/mqtt/adaptors/MqttTransportAdaptor.java` |
| JSON Adaptor | `org.thingsboard.server.transport.mqtt.adaptors.JsonMqttAdaptor` | `thingsboard/common/transport/mqtt/src/main/java/org/thingsboard/server/transport/mqtt/adaptors/JsonMqttAdaptor.java` |
| Proto Adaptor | `org.thingsboard.server.transport.mqtt.adaptors.ProtoMqttAdaptor` | `thingsboard/common/transport/mqtt/src/main/java/org/thingsboard/server/transport/mqtt/adaptors/ProtoMqttAdaptor.java` |
| Backward Compat Adaptor | `org.thingsboard.server.transport.mqtt.adaptors.BackwardCompatibilityAdaptor` | `thingsboard/common/transport/mqtt/src/main/java/org/thingsboard/server/transport/mqtt/adaptors/BackwardCompatibilityAdaptor.java` |
| JSON / Proto Converters | `org.thingsboard.server.common.adaptor.JsonConverter`, `ProtoConverter` | `thingsboard/common/proto/src/main/java/org/thingsboard/server/common/adaptor/JsonConverter.java`, `ProtoConverter.java` |

### 1.4 Transport Service & Queue Forwarding
- **Transport API & Impl:**
  - `org.thingsboard.server.common.transport.TransportService` (`thingsboard/common/transport/transport-api/src/main/java/org/thingsboard/server/common/transport/TransportService.java`)
  - `org.thingsboard.server.common.transport.SessionMsgListener` (`thingsboard/common/transport/transport-api/src/main/java/org/thingsboard/server/common/transport/SessionMsgListener.java`)
  - `org.thingsboard.server.common.transport.service.TransportActivityManager` (`thingsboard/common/transport/transport-api/src/main/java/org/thingsboard/server/common/transport/service/TransportActivityManager.java`)
  - `org.thingsboard.server.common.transport.service.DefaultTransportService` (`thingsboard/common/transport/transport-api/src/main/java/org/thingsboard/server/common/transport/service/DefaultTransportService.java`)
- **Protobuf Schemas:**
  - `thingsboard/common/proto/src/main/proto/queue.proto` (`org.thingsboard.server.gen.transport.TransportProtos`)
  - `thingsboard/common/proto/src/main/proto/transport.proto` (`org.thingsboard.server.gen.transport.TransportApiProtos`)
- **Forwarding Targets:**
  - Auth (`ValidateBasicMqttCredRequestMsg`, `ValidateDeviceX509CertRequestMsg`) -> `TbCoreTransportApiService` -> `DefaultTransportApiService` (`org.thingsboard.server.service.transport.*` trong `application`).
  - Telemetry (`POST_TELEMETRY_REQUEST`), Client Attributes (`POST_ATTRIBUTES_REQUEST`), Client-Side RPC (`TO_SERVER_RPC_REQUEST`) -> `TbRuleEngineProducerService.sendToRuleEngine` (`thingsboard/common/queue/src/main/java/org/thingsboard/server/queue/common/TbRuleEngineProducerService.java`) -> `TbRuleEngineQueueConsumerManager`.
  - Session events, Subscriptions, Get Attributes, RPC Responses/Status, Claim -> `TransportToDeviceActorMsg` -> `DefaultTbCoreConsumerService.forwardToDeviceActor` -> `TransportToDeviceActorMsgWrapper` -> `DeviceActorMessageProcessor`.
  - Downlink (`ToTransportMsg`: `GetAttributeResponseMsg`, `AttributeUpdateNotificationMsg`, `ToDeviceRpcRequestMsg`, `ToServerRpcResponseMsg`) -> `DefaultTbCoreToTransportService` -> `DefaultTransportService.processToTransportMsg` -> `MqttTransportHandler` (`SessionMsgListener`).

---

## 2. Luồng lõi (2): Two-way RPC

### 2.1 Server-Side RPC (Platform / REST / Rule Engine -> Device -> Platform)
1. **REST Entry:** `RpcV1Controller` (`/api/plugins/rpc/oneway/{deviceId}`, `/twoway/{deviceId}`) hoặc `RpcV2Controller` (`/api/rpc/oneway/{deviceId}`, `/twoway/{deviceId}`) -> `AbstractRpcController.handleDeviceRPCRequest` kiểm tra `Operation.RPC_CALL` và gọi `TbCoreDeviceRpcService.processRestApiRpcRequest`.
2. **Core -> Rule Engine:** `DefaultTbCoreDeviceRpcService.processRestApiRpcRequest` lưu `DeferredResult` vào `localToRuleEngineRpcRequests`, tạo `TbMsg` (`TbMsgType.RPC_CALL_FROM_SERVER_TO_DEVICE`) và đẩy qua `TbClusterService.pushMsgToRuleEngine`.
3. **Rule Engine Node:** `TbSendRPCRequestNode` gọi `TbContext.getRpcService().sendRpcRequestToDevice(...)` (`DefaultTbRuleEngineRpcService`).
4. **Rule Engine -> DeviceActor:** `DefaultTbRuleEngineRpcService` gửi `ToDeviceRpcRequestActorMsg` tới phân vùng `TB_CORE` của device -> `DefaultTbCoreDeviceRpcService.forwardRpcRequestToDeviceActor` -> `AppActor` -> `TenantActor` -> `DeviceActor` -> `DeviceActorMessageProcessor.processRpcRequest` (nếu persistent thì lưu qua `TbRpcService.createIfAbsent` -> `RpcService` -> `JpaRpcDao` / `RpcWriteRepository` với `RpcSubmitStrategy`).
5. **Transport -> Device (MQTT):** `DeviceActorMessageProcessor.sendToSubscriptions` -> `TbCoreToTransportService` -> `DefaultTransportService` -> `MqttTransportHandler.onToDeviceRpcRequest` publish tới `v1/devices/me/rpc/request/{requestId}` (theo dõi `PUBACK` trong `rpcAwaitingAck` qua `MqttRpcStatusUtil`).
6. **Device Reply -> REST:** Device publish tới `v1/devices/me/rpc/response/{requestId}` -> `MqttTransportHandler.processDevicePublish` -> `TransportService` -> `DeviceActorMessageProcessor.processRpcResponses` -> `DefaultTbCoreDeviceRpcService.processRpcResponseFromDeviceActor` -> `DefaultTbRuleEngineRpcService.processRpcResponseFromDevice` -> `DefaultTbCoreDeviceRpcService.processRpcResponseFromRuleEngine` -> `AbstractRpcController.reply`.

### 2.2 Client-Side / Device-Side RPC (Device -> Rule Engine -> Device)
1. Device subscribe `v1/devices/me/rpc/response/+` và publish request tới `v1/devices/me/rpc/request/{requestId}`.
2. `MqttTransportHandler.processDevicePublish` -> `JsonMqttAdaptor.convertToServerRpcRequest` -> `DefaultTransportService.process(..., ToServerRpcRequestMsg, ...)` tạo `TbMsg` (`TbMsgType.TO_SERVER_RPC_REQUEST`) gửi vào Rule Engine (`toServerRpcPendingMap`).
3. Rule Engine node `TbSendRPCReplyNode` gọi `RuleEngineRpcService.sendRpcReplyToDevice(serviceId, sessionId, requestId, body)` -> `DefaultTbRuleEngineRpcService` đẩy `ToServerRpcResponseMsg` qua `TbClusterService.pushNotificationToTransport`.
4. `DefaultTransportService.processToTransportMsg` -> `MqttTransportHandler.onToServerRpcResponse` publish tới `v1/devices/me/rpc/response/{requestId}`.

### 2.3 Danh sách Package & Class chính
| Lớp | Module | Package & Class | Đường dẫn file |
|---|---|---|---|
| REST Controllers | `application` | `org.thingsboard.server.controller.AbstractRpcController`, `RpcV1Controller`, `RpcV2Controller` | `thingsboard/application/src/main/java/org/thingsboard/server/controller/AbstractRpcController.java`, `RpcV1Controller.java`, `RpcV2Controller.java` |
| Core RPC Service | `application` | `org.thingsboard.server.service.rpc.TbCoreDeviceRpcService`, `DefaultTbCoreDeviceRpcService` | `thingsboard/application/src/main/java/org/thingsboard/server/service/rpc/TbCoreDeviceRpcService.java`, `DefaultTbCoreDeviceRpcService.java` |
| Rule Engine RPC Service | `application` | `org.thingsboard.server.service.rpc.TbRuleEngineDeviceRpcService`, `DefaultTbRuleEngineRpcService` | `thingsboard/application/src/main/java/org/thingsboard/server/service/rpc/TbRuleEngineDeviceRpcService.java`, `DefaultTbRuleEngineRpcService.java` |
| Persistent RPC Service | `application` | `org.thingsboard.server.service.rpc.TbRpcService`, `RpcSubmitStrategy`, `RpcCleanUpService` | `thingsboard/application/src/main/java/org/thingsboard/server/service/rpc/TbRpcService.java`, `RpcSubmitStrategy.java` |
| Device Actor | `application` | `org.thingsboard.server.actors.device.DeviceActor`, `DeviceActorMessageProcessor`, `ToDeviceRpcRequestMetadata`, `ToServerRpcRequestMetadata` | `thingsboard/application/src/main/java/org/thingsboard/server/actors/device/DeviceActorMessageProcessor.java` |
| Rule Engine API & Nodes | `rule-engine` | `org.thingsboard.rule.engine.api.RuleEngineRpcService`, `RuleEngineDeviceRpcRequest`, `RuleEngineDeviceRpcResponse`; `org.thingsboard.rule.engine.rpc.TbSendRPCRequestNode`, `TbSendRPCReplyNode` | `thingsboard/rule-engine/rule-engine-api/.../RuleEngineRpcService.java`; `thingsboard/rule-engine/rule-engine-components/.../rpc/TbSendRPCRequestNode.java`, `TbSendRPCReplyNode.java` |
| Domain & Actor Messages | `common/data`, `common/message` | `org.thingsboard.server.common.data.rpc.*` (`Rpc`, `RpcStatus`, `RpcKind`); `org.thingsboard.server.common.msg.rpc.*` (`ToDeviceRpcRequest`, `ToDeviceRpcRequestActorMsg`, `FromDeviceRpcResponse`, `FromDeviceRpcResponseActorMsg`) | `thingsboard/common/data/src/main/java/org/thingsboard/server/common/data/rpc/Rpc.java`; `thingsboard/common/message/src/main/java/org/thingsboard/server/common/msg/rpc/` |
| DAO & Persistence | `common/dao-api`, `dao` | `org.thingsboard.server.dao.rpc.RpcService`, `BaseRpcService`, `RpcDao`, `org.thingsboard.server.dao.sql.rpc.JpaRpcDao`, `RpcRepository`, `RpcWriteRepository`, `org.thingsboard.server.dao.model.sql.RpcEntity` | `thingsboard/dao/src/main/java/org/thingsboard/server/dao/sql/rpc/JpaRpcDao.java` |

---

## 3. Luồng lõi (3): Rule Engine & Alarms

> **Lưu ý kiến trúc:** Không có class tên `TbRuleEngineActor`; thông điệp từ queue (`QueueToRuleEngineMsg`) đi theo chuỗi `AppActor` -> `TenantActor` (kế thừa `RuleChainManagerActor`) -> `RuleChainActor` -> `RuleNodeActor`. Ngoài ra, hệ thống có 2 mô hình Alarm Rule: mô hình hiện tại dùng `CalculatedFieldType.ALARM` (`org.thingsboard.server.common.data.alarm.rule.*`) và mô hình `@Deprecated` trên Device Profile (`DeviceProfileAlarm`).

### 3.1 Domain Models (`common/data`) & Messaging (`common/message`)
- **Rule Engine Models (`org.thingsboard.server.common.data.rule` & `msg`):**
  - `RuleChain`, `RuleNode`, `RuleChainMetaData` (`thingsboard/common/data/src/main/java/org/thingsboard/server/common/data/rule/`)
  - `TbMsgType`, `TbNodeConnectionType` (`thingsboard/common/data/src/main/java/org/thingsboard/server/common/data/msg/`)
  - `TbMsg` (`thingsboard/common/message/src/main/java/org/thingsboard/server/common/msg/TbMsg.java`)
  - `TbRuleEngineActorMsg`, `QueueToRuleEngineMsg` (`thingsboard/common/message/src/main/java/org/thingsboard/server/common/msg/queue/QueueToRuleEngineMsg.java`)
- **Alarm & AlarmRule Models (`org.thingsboard.server.common.data.alarm.*` & `cf`):**
  - `Alarm`, `AlarmInfo`, `AlarmStatus` (`ACTIVE_UNACK`, `ACTIVE_ACK`, `CLEARED_UNACK`, `CLEARED_ACK`), `AlarmSeverity` (`CRITICAL`, `MAJOR`, `MINOR`, `WARNING`, `INDETERMINATE`), `AlarmApiCallResult`, `EntityAlarm` (`thingsboard/common/data/src/main/java/org/thingsboard/server/common/data/alarm/`)
  - `AlarmRuleDefinition` (`common/data/cf/AlarmRuleDefinition.java`), `AlarmCalculatedFieldConfiguration` (`common/data/cf/configuration/AlarmCalculatedFieldConfiguration.java`)
  - `AlarmRule` (`common/data/alarm/rule/AlarmRule.java`), `AlarmCondition` (`SimpleAlarmCondition`, `DurationAlarmCondition`, `RepeatingAlarmCondition`), `AlarmConditionExpression` (`SimpleAlarmConditionExpression`, `TbelAlarmConditionExpression`), `KeyFilterPredicate`, `AlarmSchedule`
  - Legacy (`@Deprecated`): `DeviceProfileAlarm`, `AlarmRule`, `AlarmCondition` trong `org.thingsboard.server.common.data.device.profile`

### 3.2 Rule Engine API & Built-in Rule Nodes (`rule-engine`)
- **API (`rule-engine/rule-engine-api` — `org.thingsboard.rule.engine.api`):**
  - `TbNode` (`init`, `onMsg`, `destroy`, `onPartitionChangeMsg`, `upgrade`)
  - `@RuleNode` annotation
  - `TbContext` (`tellSuccess`, `tellNext`, `tellSelf`, `tellFailure`, `enqueue`, `input`, `output`, `ack`, `getAlarmService`, `getRpcService`, `getTelemetryService`, `createScriptEngine`)
  - `RuleEngineAlarmService`, `RuleEngineRpcService`, `RuleEngineTelemetryService`, `ScriptEngine`
- **Built-in Rule Nodes (`rule-engine/rule-engine-components`):**
  - **Scripts / Filter / Transform:** `TbJsFilterNode` (`filter`), `TbJsSwitchNode` (`filter`), `TbTransformMsgNode` (`transform`), `TbCheckMessageNode` (`filter`), `TbMathNode` (`math`), `TbMsgGeneratorNode` (`debug`)
  - **Alarms & Telemetry/CF:** `TbAbstractAlarmNode`, `TbCreateAlarmNode`, `TbClearAlarmNode` (`action`); `TbCheckAlarmStatusNode` (`filter`); `TbMsgTimeseriesNode`, `TbMsgAttributesNode`, `TbCalculatedFieldsNode` (`telemetry`); `TbDeviceProfileNode` (`@Deprecated`, `profile`)
  - **RPC & Flow:** `TbSendRPCRequestNode`, `TbSendRPCReplyNode` (`rpc`); `TbSendRestApiCallReplyNode` (`rest`); `TbRuleChainInputNode`, `TbRuleChainOutputNode` (`flow`)

### 3.3 Runtime Actors, Services, Controllers & DAOs
| Lớp | Module | Package & Class | Đường dẫn file |
|---|---|---|---|
| Queue Consumer | `application` | `org.thingsboard.server.service.queue.DefaultTbRuleEngineConsumerService`, `TbRuleEngineQueueConsumerManager` | `thingsboard/application/src/main/java/org/thingsboard/server/service/queue/ruleengine/TbRuleEngineQueueConsumerManager.java` |
| Rule Chain Actors | `application` | `AppActor`, `TenantActor`, `RuleChainManagerActor`, `RuleChainActor`, `RuleChainActorMessageProcessor`, `RuleNodeActor`, `RuleNodeActorMessageProcessor`, `DefaultTbContext` | `thingsboard/application/src/main/java/org/thingsboard/server/actors/ruleChain/` |
| Script Engines | `application` | `org.thingsboard.server.service.script.RuleNodeScriptEngine`, `RuleNodeJsScriptEngine`, `RuleNodeTbelScriptEngine` | `thingsboard/application/src/main/java/org/thingsboard/server/service/script/` |
| Rule Chain & Call Services | `application` | `TbRuleChainService` / `DefaultTbRuleChainService`, `RuleEngineCallService` / `DefaultRuleEngineCallService` | `thingsboard/application/src/main/java/org/thingsboard/server/service/rule/`, `service/ruleengine/` |
| Alarm Runtime & CF State | `application` | `AlarmSubscriptionService` / `DefaultAlarmSubscriptionService`, `TbAlarmService` / `DefaultTbAlarmService`, `AlarmCalculatedFieldState`, `AlarmRuleState` | `thingsboard/application/src/main/java/org/thingsboard/server/service/telemetry/DefaultAlarmSubscriptionService.java`, `service/entitiy/alarm/`, `service/cf/ctx/state/alarm/` |
| REST Controllers | `application` | `RuleChainController`, `RuleEngineController`, `AlarmController`, `AlarmRuleController`, `AlarmCommentController` | `thingsboard/application/src/main/java/org/thingsboard/server/controller/` |
| DAO Services & JPA | `common/dao-api`, `dao` | `RuleChainService` / `BaseRuleChainService`, `RuleChainDao` / `JpaRuleChainDao`, `RuleNodeDao` / `JpaRuleNodeDao`, `BaseRuleNodeStateService`; `AlarmService` / `BaseAlarmService`, `AlarmDao` / `JpaAlarmDao`, `AlarmEntity`, `AlarmInfoEntity`, `EntityAlarmEntity` | `thingsboard/dao/src/main/java/org/thingsboard/server/dao/rule/`, `dao/alarm/`, `dao/sql/alarm/` |

---

## 4. Luồng lõi (4): Asset / Device Entity & Attributes

### 4.1 Domain Models (`common/data`)
- `org.thingsboard.server.common.data.asset.Asset`, `AssetInfo` (`common/data/src/main/java/org/thingsboard/server/common/data/asset/`)
- `org.thingsboard.server.common.data.Device`, `DeviceInfo` (`common/data/src/main/java/org/thingsboard/server/common/data/Device.java`, `DeviceInfo.java`)
- `org.thingsboard.server.common.data.relation.EntityRelation`, `EntityRelationInfo`, `RelationTypeGroup` (`CONTAINS_TYPE`, `MANAGES_TYPE`, `USES_TYPE`, ...)
- `org.thingsboard.server.common.data.AttributeScope` (`CLIENT_SCOPE(1)`, `SERVER_SCOPE(2)`, `SHARED_SCOPE(3)`)
- `org.thingsboard.server.common.data.kv.*`: `KvEntry`, `AttributeKvEntry`, `BaseAttributeKvEntry`, `TsKvEntry`, `BasicTsKvEntry`

### 4.2 REST Controllers & Application Services (`application`)
| Nhóm | Controller & Endpoints chính | Application Service |
|---|---|---|
| **Asset** | `AssetController` (`/api/asset`, `/api/asset/{assetId}`, `/api/asset/info/{assetId}`, `/api/tenant/assets`, `/api/customer/{customerId}/assets`, `/api/user/assets`, `/api/assets`, `/api/asset/bulk_import`), `AssetProfileController` | `TbAssetService` / `DefaultTbAssetService` (`org.thingsboard.server.service.entitiy.asset`) |
| **Device** | `DeviceController` (`/api/device`, `/api/device-with-credentials`, `/api/device/{deviceId}`, `/api/device/{deviceId}/credentials`, `/api/tenant/devices`, `/api/customer/{customerId}/devices`, `/api/customer/device/{deviceName}/claim`, `/api/device/bulk_import`), `DeviceProfileController` | `TbDeviceService` / `DefaultTbDeviceService` (`org.thingsboard.server.service.entitiy.device`) |
| **EntityRelation** | `EntityRelationController` (`/api/relation`, `/api/v2/relation`, `/api/relations`, `/api/relations/from/{fromType}/{fromId}`, `/api/relations/to/{toType}/{toId}`, `/api/relations/info`) | `TbEntityRelationService` / `DefaultTbEntityRelationService` (`org.thingsboard.server.service.entitiy.entity.relation`) |
| **Attributes & Telemetry** | `TelemetryController` (`@RequestMapping("/api/plugins/telemetry")`: `GET .../keys/attributes`, `GET .../values/attributes/{scope}`, `POST .../{entityType}/{entityId}/{scope}`, `POST .../attributes/{scope}`, `DELETE .../{scope}`, `GET .../values/timeseries`, `POST .../timeseries/{scope}`) | `TelemetrySubscriptionService` / `DefaultTelemetrySubscriptionService`, `TbTelemetryService` / `DefaultTbTelemetryService`, `InternalTelemetryService` (`org.thingsboard.server.service.telemetry`) |

### 4.3 DAO Services, Repositories & JPA Entities (`common/dao-api` & `dao`)
| Entity | Service Interface (`common/dao-api`) | Service Impl (`dao`) | DAO & Repository (`dao`) | JPA Entity (`org.thingsboard.server.dao.model.sql*`) |
|---|---|---|---|---|
| **Asset** | `AssetService` | `BaseAssetService` | `AssetDao` / `JpaAssetDao` (`AssetRepository`), `AssetInfoDao` / `JpaAssetInfoDao` | `AbstractAssetEntity`, `AssetEntity`, `AssetInfoEntity` |
| **Device** | `DeviceService` | `DeviceServiceImpl` | `DeviceDao` / `JpaDeviceDao` (`DeviceRepository`), `DeviceInfoDao`, `DeviceCredentialsDao` | `AbstractDeviceEntity`, `DeviceEntity`, `DeviceInfoEntity`, `DeviceCredentialsEntity` |
| **EntityRelation** | `RelationService` | `BaseRelationService` | `RelationDao` / `JpaRelationDao` (`RelationRepository`, `SqlRelationInsertRepository`) | `RelationEntity` (`RelationCompositeKey`) |
| **Attributes** | `AttributesService` | `BaseAttributesService`, `CachedAttributesService` (`AttributeCaffeineCache` / `AttributeRedisCache`) | `AttributesDao` / `JpaAttributeDao` (`AttributeKvRepository`, `AttributeKvInsertRepository`) | `AttributeKvEntity` (`AttributeKvCompositeKey`, table `attribute_kv`) |
| **Timeseries** | `TimeseriesService` | `BaseTimeseriesService` | `TimeseriesDao` (`JpaSqlTimeseriesDao`, `TimescaleTimeseriesDao`, `CassandraBaseTimeseriesDao`), `TimeseriesLatestDao` (`SqlTimeseriesLatestDao`, `CachedRedisSqlTimeseriesLatestDao`) | `TsKvEntity` (`ts_kv`), `TsKvLatestEntity` (`ts_kv_latest`), `TimescaleTsKvEntity` |

### 4.4 Actor Handling cho Attributes & Telemetry (`application`)
- `DefaultTbCoreConsumerService` -> `AppActor` -> `TenantActor` -> `DeviceActor` / `DeviceActorMessageProcessor`:
  - Xử lý `SubscribeToAttributeUpdatesMsg`, `GetAttributeRequestMsg` (đọc `CLIENT_SCOPE`/`SHARED_SCOPE` từ `AttributesService` và trả `GetAttributeResponseMsg` qua `TbCoreToTransportService`), và `DEVICE_ATTRIBUTES_UPDATE_TO_DEVICE_ACTOR_MSG` (`DeviceAttributesEventNotificationMsg` đẩy `AttributeUpdateNotificationMsg` xuống các session đang subscribe `SHARED_SCOPE`).
- `DefaultTelemetrySubscriptionService` sau khi ghi DB sẽ đẩy sự kiện tới `SubscriptionManagerService` (WebSocket) và `CalculatedFieldQueueService` -> `CalculatedFieldManagerActor` -> `CalculatedFieldEntityActor` / `CalculatedFieldEntityMessageProcessor`.

---

## 5. Luồng lõi (5): JWT / RBAC Security

### 5.1 Spring Security Configuration & Filter Chain (`application`)
- **File:** `thingsboard/application/src/main/java/org/thingsboard/server/config/ThingsboardSecurityConfiguration.java`
- **Class:** `org.thingsboard.server.config.ThingsboardSecurityConfiguration` (`@EnableWebSecurity`, `@EnableMethodSecurity`)
- **Headers & Entrypoints:**
  - Headers: `X-Authorization`, `Authorization` (`Bearer ` / `ApiKey `), query param `token` (WebSocket `/api/ws/**`).
  - Auth endpoints: `/api/auth/login`, `/api/auth/login/public`, `/api/auth/token`, `/api/auth/user`, `/api/auth/logout`, `/api/auth/2fa/**`.
  - Protected: `/api/**`, `/apiTrendz/**` (bỏ qua `/api/noauth/**`, `/api/license/**`, `/api/images/public/**`, ...).
- **Thứ tự Filter chính trong `filterChain`:**
  1. `NonProductionHeaderFilter` -> `SystemSetupFilter` -> `AuthExceptionHandler`
  2. `RestLoginProcessingFilter` (`/api/auth/login`), `RestPublicLoginProcessingFilter` (`/api/auth/login/public`)
  3. `JwtTokenAuthenticationProcessingFilter` (dùng `SkipPathRequestMatcher` + `JwtHeaderTokenExtractor`)
  4. `ApiKeyTokenAuthenticationProcessingFilter` (dùng `ApiKeyHeaderTokenExtractor`)
  5. `RefreshTokenProcessingFilter` (`/api/auth/token`)
  6. `PayloadSizeFilter` -> `RateLimitProcessingFilter`
- **AuthenticationManager (`ProviderManager`):** `RestAuthenticationProvider`, `JwtAuthenticationProvider`, `ApiKeyAuthenticationProvider`, `RefreshTokenAuthenticationProvider`.

### 5.2 JWT Token Factory, Extractors, Providers & Token Outdating (`application`)
- **Token Factory & Models (`org.thingsboard.server.service.security.model.token`):**
  - `JwtTokenFactory` (`thingsboard/application/src/main/java/org/thingsboard/server/service/security/model/token/JwtTokenFactory.java`): HS512, claims (`SCOPES`, `USER_ID`, `FIRST_NAME`, `LAST_NAME`, `ENABLED`, `IS_PUBLIC`, `TENANT_ID`, `CUSTOMER_ID`, `SESSION_ID`); `parseAccessJwtToken` nạp `MergedUserPermissions` từ `UserPermissionsService`.
  - `AccessJwtToken`, `RawAccessJwtToken`, `ApiKeyAuthRequest`.
- **Settings & Extractors (`org.thingsboard.server.service.security.auth.*`):**
  - `JwtSettingsService` / `DefaultJwtSettingsService`, `JwtSettingsValidator`
  - `TokenExtractor`, `AbstractHeaderTokenExtractor`, `JwtHeaderTokenExtractor`, `ApiKeyHeaderTokenExtractor`, `JwtQueryTokenExtractor`
  - `JwtAuthenticationProvider`, `RefreshTokenAuthenticationProvider`, `RestAuthenticationProvider`, `ApiKeyAuthenticationProvider`, `AbstractAuthenticationProvider`
  - `TokenOutdatingService` / `DefaultTokenOutdatingService` (cache `UsersSessionInvalidation` theo `userId`/`sessionId` vs `issuedAt`)

### 5.3 `SecurityUser`, `Authority`, RBAC Models & AccessControl (`common/data` & `application`)
| Thành phần | Module | Package & Class | Đường dẫn file |
|---|---|---|---|
| `SecurityUser` & `UserPrincipal` | `application` | `org.thingsboard.server.service.security.model.SecurityUser`, `UserPrincipal` | `thingsboard/application/src/main/java/org/thingsboard/server/service/security/model/SecurityUser.java` |
| `Authority` Enum | `common/data` | `org.thingsboard.server.common.data.security.Authority` (`SYS_ADMIN`, `TENANT_ADMIN`, `CUSTOMER_USER`, `REFRESH_TOKEN`, `PRE_VERIFICATION_TOKEN`, `MFA_CONFIGURATION_TOKEN`) | `thingsboard/common/data/src/main/java/org/thingsboard/server/common/data/security/Authority.java` |
| `Resource` & `Operation` Enums | `common/data` | `org.thingsboard.server.common.data.permission.Resource`, `Operation` (`READ`, `WRITE`, `CREATE`, `DELETE`, `RPC_CALL`, `READ_ATTRIBUTES`, `WRITE_ATTRIBUTES`, `READ_TELEMETRY`, `WRITE_TELEMETRY`, ...) | `thingsboard/common/data/src/main/java/org/thingsboard/server/common/data/permission/Resource.java`, `Operation.java` |
| `Role` & `GroupPermission` | `common/data` | `org.thingsboard.server.common.data.role.Role`, `RoleType` (`GENERIC`, `GROUP`); `org.thingsboard.server.common.data.permission.GroupPermission`, `MergedUserPermissions` | `thingsboard/common/data/src/main/java/org/thingsboard/server/common/data/role/Role.java`, `permission/GroupPermission.java` |
| `AccessControlService` | `application` | `org.thingsboard.server.service.security.permission.AccessControlService`, `DefaultAccessControlService` | `thingsboard/application/src/main/java/org/thingsboard/server/service/security/permission/DefaultAccessControlService.java` |
| Authority Permission Checkers | `application` | `Permissions`, `AbstractPermissions`, `PermissionChecker`, `SysAdminPermissions`, `TenantAdminPermissions`, `CustomerUserPermissions`, `MfaConfigurationPermissions` | `thingsboard/application/src/main/java/org/thingsboard/server/service/security/permission/` |
| Permission & Owner Caches | `application` | `UserPermissionsService` / `DefaultUserPermissionsService`, `OwnersCacheService` / `DefaultOwnersCacheService` | `thingsboard/application/src/main/java/org/thingsboard/server/service/security/permission/` |
| System Security & Validator | `application` | `SystemSecurityService` / `DefaultSystemSecurityService`, `AccessValidator` | `thingsboard/application/src/main/java/org/thingsboard/server/service/security/` |

### 5.4 Controllers & DAOs cho Auth / RBAC
- **Controllers (`org.thingsboard.server.controller`):** `AuthController`, `BaseController`, `UserController`, `RoleController`, `GroupPermissionController`, `UserPermissionsController`, `TenantController`, `CustomerController`, `TwoFactorAuthController`, `OAuth2Controller`.
- **Services & DAOs (`common/dao-api` & `dao`):** `UserService` / `UserServiceImpl`, `UserDao` / `JpaUserDao` (`UserEntity`, `UserCredentialsEntity`), `RoleService` / `RoleServiceImpl` (`RoleEntity`), `GroupPermissionService` / `GroupPermissionServiceImpl` (`GroupPermissionEntity`), `SecuritySettingsService` / `DefaultSecuritySettingsService`.
