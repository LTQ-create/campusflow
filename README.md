# CampusFlow 校园活动与资源预约平台

做这个项目的初衷，是想把《黑马点评》里学到的高并发抢购、分布式锁、Redis Stream 异步削峰和多级缓存套路，真正落到一个自己熟悉且完整可控的业务里。所以我把原来偏社交点评的场景改成了**校园活动报名 + 实验室/研讨室资源预约**，重点把名额抢占、售罄候补自动递补、缓存击穿/穿透防护以及压测对账跑通了一遍。

整体代码包结构和组件命名尽量对齐了黑马点评的工程习惯（`Result`、`UserHolder`、`RefreshTokenInterceptor` + `LoginInterceptor`、`CacheClient`、`RedisData`、`RedisIdWorker`、`SimpleRedisLock`、`IService` / `ServiceImpl`、`WebExceptionAdvice`），技术栈用的是 **Java 17 + Spring Boot 3.3 + MyBatis-Plus 3.5 + MySQL 8 + Redis 7 (Lua / ZSet / Stream) + Redisson + Hutool**。

---

## 核心设计思路

### 1. 高并发抢名额：Redis + Lua + Stream 异步削峰

校园讲座或者热门场地开放预约时，瞬间请求量集中在几秒内，如果直接在数据库里查库存再扣减很容易锁表或超卖。我的做法是：

- 在调用 Lua 脚本前先用 `RedisIdWorker` 生成全局唯一 `registrationId`，保证 Redis Stream 消息和 MySQL 主键一致；
- `enroll.lua` 在单次原子执行里完成：活动发布状态与时间窗校验 -> 用户状态/学院/角色/黑名单过滤 -> `Set` 判断是否已报名 / `ZSet` 判断是否在候补队列 -> `DECR` 扣减库存 -> `XADD` 写入 `cf:stream:enroll`；
- 后台消费者 `EnrollStreamConsumer` 读取消费组 `cg-enroll`，通过独立的 `StreamMessageDispatcher` 调用 `@Transactional` 落库方法（避免同类自调用导致 Spring 事务代理失效），完成幂等插入、条件更新 MySQL 库存和记录状态审计日志。
- 在数据库表 `cf_registration` 上加了一个可空字段 `active_flag`（有效占座/候补为 `1`，取消后置 `NULL`），配合联合唯一索引 `uk_active_enroll (activity_id, user_id, active_flag)`，既能保证同一用户对同一活动在 DB 层绝不重复报名，也不影响取消后重新报名。

### 2. 售罄候补与取消自动递补

名额抢光后，用户可以通过 `waitlist_join.lua` 进入 Redis `ZSet` 候补队列（按 `(nowMs - epoch) * 1000 + seq` 保证严格先来先服务）。

在实现“有人取消后自动递补队首候补者”时，如果取消直接把库存 `INCR` 回公共库存，并发的新报名请求就会插队抢走本来属于候补者的名额。所以我在 `cancel_enroll.lua` 里分了两条路径：
- 若当前候补队列为空：直接 `INCR` 公共库存并投递 `CANCEL_RELEASE`；
- 若存在候补队列：不放回公共库存，而是原子递增专属配额 `cf:act:promote_quota:{id}` 并投递 `PROMOTE_TRIGGER`；`WaitlistStreamConsumer` 在 Redisson 分布式锁 `cf:lock:promote:{id}` 保护下，先确认取消方 MySQL 状态已更新为 `CANCELLED`（若原报名消息还没落库则抛异常交由 PEL 补偿重试，不提前弹出候补），再执行 `promote_waitlist.lua` 弹出队首合法候补者完成 `WAITLISTED -> ENROLLED` 流转。

同时加了 `PendingMessageRecoveryTask` 每 5 秒扫描一次 Redis Stream 的 Pending Entries List (PEL) 做异常补偿，超过 5 次失败自动转储到 `cf_stream_dead_letter` 死信表。

### 3. 热点活动缓存防护 (`CacheClient`)

- **防穿透**：查不到活动时写入空字符串 `""` 并设短 TTL（默认 120s），拦住恶意不存在 ID；
- **防雪崩**：普通活动详情在写入时加随机 TTL 抖动，同时支持启动预热（`StartupWarmupRunner`）；
- **防击穿**：热点活动使用 `RedisData` 逻辑过期 + Redisson 互斥锁异步重建。逻辑过期时先返回旧详情，并用本地 `rebuildingKeys` 去重后交给线程池在 Redisson 锁保护下刷新缓存，详情展示再叠加 Redis 实时剩余库存与候补人数。
- 统计组件 `CacheMetrics` 基于 `LongAdder` 记录总请求、命中、空值命中、逻辑过期命中与重建次数，通过 `/metrics/cache` 暴露出来方便压测观察。

---

## 目录结构

```text
campusflow/
├── pom.xml                                  # Spring Boot 3.3.5 + MyBatis-Plus 3.5.7 + Redisson 3.37 + Hutool 5.8
├── Dockerfile & docker-compose.yml          # MySQL 8.0 + Redis 7.2
├── sql/
│   ├── schema.sql                           # 6 张核心表结构
│   └── seed.sql                             # 种子账号与 5 个示例活动/资源
├── benchmark/
│   ├── jmeter/                              # 500并发报名 & 200并发热点缓存 JMX 计划
│   └── scripts/
│       ├── live_e2e_test.py                 # 全链路功能 + 500并发自动验证脚本
│       ├── prepare_benchmark_data.py        # JMeter CSV 数据准备脚本
│       ├── verify_consistency.py            # Redis-MySQL 一致性 & JTL 指标统计脚本
│       └── run_benchmark.sh                 # JMeter 一键跑测脚本
└── src/
    ├── main/resources/
    │   ├── application.yml
    │   ├── unlock.lua                       # SimpleRedisLock 原子释放锁脚本
    │   └── lua/                             # enroll / waitlist_join / waitlist_leave / cancel_enroll / promote_waitlist
    ├── main/java/com/campusflow/
    │   ├── CampusFlowApplication.java
    │   ├── config/                          # MvcConfig, MybatisConfig, RedissonConfig, RedisConfig, OpenApiConfig, WebExceptionAdvice
    │   ├── controller/                      # UserController, ActivityController, RegistrationController, MetricsController
    │   ├── dto/                             # Result, UserDTO, LoginFormDTO, RegisterFormDTO 等
    │   ├── entity/ & mapper/                # 实体与 MyBatis-Plus Mapper
    │   ├── service/ & service/impl/         # IUserService, IActivityService, IRegistrationService, IReconciliationService
    │   ├── stream/                          # StreamInitializer, StreamMessageDispatcher, StreamPersistenceService, Consumers, PEL Recovery
    │   └── utils/                           # CacheClient, RedisData, CacheMetrics, RedisIdWorker, SimpleRedisLock, UserHolder, Interceptors
    └── test/java/com/campusflow/            # 单元测试 (11 个用例)
```

---

## 本地运行与测试

### 1. 启动 MySQL 和 Redis

可用 Docker Compose 一键拉起：

```bash
docker compose up -d mysql redis
```

或者在本机用 Homebrew 启动并导入表结构与种子数据：

```bash
brew services start redis
brew services start mysql
mysql -u root -pcampusflow_root < sql/schema.sql
mysql -u root -pcampusflow_root < sql/seed.sql
```

### 2. 运行单元测试与启动服务

```bash
mvn test
mvn package -DskipTests
java -jar target/campusflow-1.0.0.jar
```

启动后接口文档在 `http://localhost:8080/swagger-ui.html`，种子账号默认密码统一为 `Campus@123`（管理员 `admin`、教师 `teacher_zhang`、学生 `stu_li` / `stu_wang` / 黑名单测试账号 `stu_blocked`）。

### 3. 全链路与 500 并发本地测试

我写了一个不依赖外部工具的 Python 脚本 [live_e2e_test.py](benchmark/scripts/live_e2e_test.py)，启动服务后可直接跑完权限拦截、黑名单与候补自动递补、热点缓存穿透以及 500 并发抢名额压测：

```bash
python3 benchmark/scripts/live_e2e_test.py --base-url http://localhost:8080
```

在本机（Apple Silicon macOS + JDK 17 + MySQL + Redis）上的实测记录：
- **单元测试（`mvn test`）**：11/11 全部通过（`PasswordEncoderTest`、`RedisIdWorkerTest`、`SimpleRedisLockTest`、`CacheClientTest`、`RegistrationServiceTest`）。
- **业务闭环验证**：未登录 401、普通学生访问 `/admin/**` 403、验证码登录、黑名单拦截、5 名额抢光后 FIFO 候补、取消后自动递补 `WAITLIST_PROMOTED` 及状态审计日志均正常通过。
- **热点缓存 + 空 ID 穿透压测（200 线程、4000 次请求）**：缓存命中率 **99.68%**（命中 3800、空值哨兵命中 187、冷加载回源 13）。
- **500 并发抢名额压测（1200 名学生 + 300 条重复请求争抢 1000 名额）**：成功报名 1000、售罄拒绝 200、防重拦截 300、HTTP 错误 0；耗时 0.66s，吞吐量 **2287.1 QPS**，**P95 延迟 51.72ms**；对账接口返回 `redisStock=0`、`mysqlRemainingStock=0`、`mysqlDuplicateEnrolledUsers=0`、`consistent=true`。
