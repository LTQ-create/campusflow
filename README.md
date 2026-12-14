# CampusFlow 校园活动与资源预约平台

基于 **黑马点评（`hm-dianping`）工程结构与规范** 打造的 **Spring Boot 3.3 + MyBatis-Plus 3.5 + MySQL + Redis 7 (Lua / ZSet / Stream) + Redisson + Hutool** 高并发校园活动报名与资源预约平台。

---

## 与黑马点评一致的代码规范

| 模块 | 黑马点评 (`com.hmdp`) | CampusFlow (`com.campusflow`) | 说明 |
| :--- | :--- | :--- | :--- |
| 统一返回 | `dto.Result` | `dto.Result` | `success`、`errorMsg`、`data`、`total`；`Result.ok(...)` / `Result.fail(...)` |
| 登录鉴权 | `RefreshTokenInterceptor` + `LoginInterceptor` + `UserHolder` | 同名双拦截器 + `UserHolder` + `MvcConfig` | 支持密码/验证码登录，Redis Hash 存登录态并自动续期，ThreadLocal 防内存泄漏 |
| 缓存工具 | `utils.CacheClient` + `utils.RedisData` | `utils.CacheClient` + `utils.RedisData` + `utils.CacheMetrics` | 空值缓存防穿透、随机 TTL 防雪崩、逻辑过期 + Redisson 互斥锁异步重建防击穿 |
| 分布式 ID | `utils.RedisIdWorker` | `utils.RedisIdWorker` | 基于 Redis `INCR` 的 64 位趋势递增全局唯一 ID |
| 分布式锁 | `utils.ILock` + `SimpleRedisLock` + `unlock.lua` | `utils.ILock` + `SimpleRedisLock` + `unlock.lua` + Redisson `RLock` | 既保留黑马点评 Lua 原子锁，又在候补递补与热点重建中使用 Redisson 锁 |
| 业务层 | `service.I*Service` + `service.impl.*ServiceImpl` (`ServiceImpl<M, T>`) | 完全对齐 | 继承 MyBatis-Plus `IService` / `ServiceImpl`，启用 `@EnableAspectJAutoProxy(exposeProxy = true)` |
| 异常处理 | `config.WebExceptionAdvice` | `config.WebExceptionAdvice` | `@RestControllerAdvice` 全局拦截异常并返回 `Result.fail(...)` |

---

## 核心业务流程

### 1. 高并发限额报名（Lua + Redis Stream 异步削峰）

```mermaid
sequenceDiagram
    participant U as 客户端
    participant C as RegistrationController
    participant Lua as Redis enroll.lua
    participant S as Redis Stream (cf:stream:enroll)
    participant W as EnrollStreamConsumer
    participant DB as MySQL

    U->>C: POST /registration/enroll/{id}
    C->>C: RedisIdWorker.nextId("reg") 生成全局 ID
    C->>Lua: EVAL enroll.lua (规则/时间窗/黑名单/防重/扣库存/XADD)
    alt 校验不通过或售罄
        Lua-->>C: 返回 -5..-1 或 0
        C-->>U: Result.fail(...)
    else 抢占成功
        Lua->>S: XADD ENROLL (registrationId, activityId, userId)
        Lua-->>C: 返回 1
        C-->>U: Result.ok(EnrollResultDTO)
        W->>S: XREADGROUP cg-enroll
        W->>DB: @Transactional 幂等落库 + 条件扣减库存 + 写状态审计日志
        W->>S: XACK
    end
```

### 2. 售罄候补与取消自动递补

- 名额抢光后，用户调用 `POST /registration/waitlist/{id}` 通过 `waitlist_join.lua` 按严格递增 FIFO 分值写入 Redis `ZSet` 并返回当前名次。
- 已报名用户调用 `POST /registration/cancel/{id}` 时，`cancel_enroll.lua` 判断若 `ZCARD waitlist > 0`，则不直接回滚公共库存，而是递增 `cf:act:promote_quota:{id}` 锁定递补配额并投递 `PROMOTE_TRIGGER` 事件。
- `WaitlistStreamConsumer` 在 Redisson 锁 `cf:lock:promote:{id}` 保护下，先确认取消方 MySQL 记录已置为 `CANCELLED`，再执行 `promote_waitlist.lua` 弹出队首合法候补者并完成 `WAITLISTED -> ENROLLED` 状态流转与日志审计。
- `PendingMessageRecoveryTask` 每 5 秒扫描 PEL 对异常/乱序消息补偿重试，超过 5 次转入 `cf_stream_dead_letter` 死信表。

---

## 项目结构

```text
campusflow/
├── pom.xml                                  # Spring Boot 3.3.5 + MyBatis-Plus 3.5.7 + Redisson 3.37 + Hutool 5.8
├── Dockerfile & docker-compose.yml          # MySQL 8.0 + Redis 7.2 一键编排
├── sql/
│   ├── schema.sql                           # 6 张表 + uk_active_enroll (可空 active_flag 唯一约束)
│   └── seed.sql                             # 种子账号 (admin/teacher_zhang/stu_li/stu_wang/stu_blocked) 与 5 个示例活动
├── benchmark/
│   ├── jmeter/                              # 500并发报名 & 200并发热点缓存压测 JMX
│   └── scripts/
│       ├── live_e2e_test.py                 # 全链路功能 + 500并发实测自动化脚本
│       ├── prepare_benchmark_data.py        # JMeter CSV 数据准备脚本
│       ├── verify_consistency.py            # 双端一致性 & JTL 指标核验脚本
│       └── run_benchmark.sh                 # JMeter 一键压测脚本
└── src/
    ├── main/resources/
    │   ├── application.yml
    │   ├── unlock.lua                       # SimpleRedisLock 原子释放锁脚本
    │   └── lua/                             # enroll / waitlist_join / waitlist_leave / cancel_enroll / promote_waitlist
    ├── main/java/com/campusflow/
    │   ├── CampusFlowApplication.java
    │   ├── config/                          # MvcConfig, MybatisConfig, RedissonConfig, RedisConfig, OpenApiConfig, WebExceptionAdvice
    │   ├── controller/                      # UserController, ActivityController, RegistrationController, MetricsController
    │   ├── dto/                             # Result, UserDTO, LoginFormDTO, RegisterFormDTO, ActivityFormDTO 等
    │   ├── entity/                          # User, Activity, ActivityBlacklist, Registration, RegistrationStateLog, StreamDeadLetter
    │   ├── mapper/                          # MyBatis-Plus Mappers
    │   ├── service/ & service/impl/         # IUserService, IActivityService, IRegistrationService, IReconciliationService
    │   ├── stream/                          # StreamInitializer, StreamMessageDispatcher, StreamPersistenceService, Consumers, PEL Recovery
    │   └── utils/                           # CacheClient, RedisData, CacheMetrics, RedisIdWorker, SimpleRedisLock, UserHolder, Interceptors
    └── test/java/com/campusflow/            # 单元测试 (11/11 通过)
```

---

## 本地启动与测试

### 1. 启动 MySQL 与 Redis（Docker 或 Homebrew）

```bash
# 方式 A：Docker Compose
docker compose up -d mysql redis

# 方式 B：macOS Homebrew 本地服务
brew services start redis
brew services start mysql
mysql -u root -pcampusflow_root < sql/schema.sql
mysql -u root -pcampusflow_root < sql/seed.sql
```

### 2. 编译测试与启动服务

```bash
mvn test
mvn package -DskipTests
java -jar target/campusflow-1.0.0.jar
```

Swagger UI：`http://localhost:8080/swagger-ui.html`（默认种子账号统一密码：`Campus@123`）

### 3. 运行全链路与 500 并发压测

```bash
python3 benchmark/scripts/live_e2e_test.py --base-url http://localhost:8080
```

---

## 实测验证结果（本地 macOS + JDK 17 + MySQL + Redis）

- **单元测试 (`mvn test`)**：`11/11` 通过（0 Failures, 0 Errors, 0 Skipped）
  - `PasswordEncoderTest`、`RedisIdWorkerTest`、`SimpleRedisLockTest`、`CacheClientTest`、`RegistrationServiceTest`
- **全链路端到端验证 (`live_e2e_test.py`)**：
  - 认证与权限拦截：验证码登录、Token Redis 续期、注销失效、`/admin/**` RBAC 拦截全部通过。
  - 候补与自动递补闭环：黑名单拦截、5 名额抢光后 FIFO 入队、取消触发异步自动递补与审计日志落库通过。
  - 热点缓存与防穿透压测（200 并发、4000 次请求含空 ID 穿透）：缓存命中率 **`99.68%`**（`hitCount=3800`, `nullHitCount=187`, `missCount=13`）。
  - 500 并发限额抢名额压测（1200 名学生 + 300 次故意重复请求争抢 1000 名额）：
    - 成功报名 `1000`、售罄拒绝 `200`、防重拦截 `300`，总耗时 `0.66s`，吞吐量 **`2287.1 QPS`**，**P95 延迟 `51.72ms`**。
    - Redis 与 MySQL 对账结果：`redisStock=0`、`mysqlRemainingStock=0`、`mysqlEnrolledCount=1000`、`mysqlDuplicateEnrolledUsers=0`、`consistent=true`（零超卖、零重复报名）。
