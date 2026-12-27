# 数据库 Schema 版本迁移（Flyway）

oasis-admin 使用 [Flyway](https://flywaydb.org/) 管理 MySQL schema 版本。应用启动时自动执行迁移，
无需再手动建表。相关 issue：#15。

## 工作原理

- 依赖：`flyway-core` + `flyway-mysql`（Flyway 10 起 MySQL 支持独立成模块），版本由 Spring Boot parent 管理。
- 迁移脚本位置：`oasis-admin/src/main/resources/db/migration/`。
- 配置（`oasis-admin/src/main/resources/application.properties`）：

  ```properties
  spring.flyway.enabled=true
  spring.flyway.locations=classpath:db/migration
  spring.flyway.baseline-on-migrate=true
  spring.flyway.baseline-version=1
  ```

- 执行时机：Spring Boot 在容器刷新阶段创建 `flywayInitializer` 时执行迁移。
  mybatis-spring-boot 的 `MybatisDependsOnDatabaseInitializationDetector` 会让
  `SqlSessionFactory` / `SqlSessionTemplate` 依赖该 initializer，因此**任何 Mapper 的数据库访问
  都发生在迁移完成之后**；`@Scheduled` 调度任务在容器刷新完成后才启动，同样安全。
  HikariCP 连接池本身先于 Flyway 创建（Flyway 需要它），但业务 Bean 在迁移完成前不会拿到连接执行业务 SQL。

## 基线与已有数据库兼容

`V1__init.sql` 是从现有 MySQL 8.0 库导出的完整基线 DDL（20 张表）。

| 场景 | 行为 |
| --- | --- |
| **空库**（全新部署） | 直接执行 `V1__init.sql` 建全部表，然后依次执行后续版本 |
| **已有表的旧库**（无 `flyway_schema_history`） | `baseline-on-migrate=true` 自动在版本 1 打基线标记，**跳过 V1**，只执行 > 1 的迁移，存量数据不动 |
| **已纳入管理的库** | 按 `flyway_schema_history` 增量执行未应用的迁移 |

> 基线版本固定为 1（`baseline-version=1`），不要调高，否则旧库会漏掉 V1 之后、基线之前的迁移。
> 连接用户需要 DDL 权限（CREATE / ALTER / DROP / INDEX / REFERENCES 等）。

注意：基线只包含 DDL，不含菜单 / 角色 / 管理员等种子数据；全新库的业务初始化数据需另行导入（后续 issue 跟进）。

## 迁移脚本规范

### 命名

```
V{version}__{description}.sql
```

- 前缀 `V` 大写；版本号与描述之间是**两个下划线** `__`；描述用蛇形小写英文。
- 版本号单调递增：`V2__add_job_tag.sql`、`V3__alter_user_email_length.sql`……
  也允许点分多段（`V2.1__...`），但本项目统一用单调整数，简单直观。
- 示例：

  ```
  db/migration/
  ├── V1__init.sql                 # 基线（已冻结，禁止修改）
  ├── V2__add_job_tag.sql
  └── V3__alter_user_email_length.sql
  ```

### 编写规则

1. **已应用的脚本不可变**：Flyway 会校验 checksum，改动已发布脚本会导致启动失败。
   写错了就新增一个修复脚本（如 `V4__fix_xxx.sql`），不要改历史文件。
2. **一个脚本只做一件事**，便于审查与定位问题；表变更与数据回填尽量分开。
3. **向前兼容**：加列给默认值或允许 NULL；删列 / 改名分两步走（先停写、再删除），
   保证滚动发布期间新旧代码都能跑。
4. MySQL DDL 是隐式提交的，**迁移失败不会自动回滚**：失败后修复脚本或库，
   再执行 `flyway repair`（或手动清理 `flyway_schema_history` 中失败行）后重启。
5. 大表 DDL 评估锁表时间，必要时用 Online DDL（`ALGORITHM=INPLACE, LOCK=NONE`）
   或 gh-ost / pt-osc 在低峰期手工执行，再补一个等价迁移脚本对齐版本。
6. 不使用 `DROP DATABASE` / `DROP TABLE` 清库类语句；重复执行类语句（`CREATE TABLE IF NOT EXISTS`）
   仅在确有幂等需求时使用。

### 新增一次变更的流程

1. 从 master 拉分支，在 `db/migration/` 新增 `V{next}__{description}.sql`。
2. 本地起一个空库和一份带数据的旧库各验证一遍（见下）。
3. `mvn -f oasis-admin/pom.xml verify` 通过后提 PR，PR 描述里贴出迁移脚本要点。
4. 合并后随发布自动执行；发布前备份数据库。

## 本地验证

```bash
# 空库：应执行 V1 并建出全部表
docker exec mysql mysql -uroot -p123456 -e "CREATE DATABASE oasis_flyway_demo"
OASIS_DB_URL='jdbc:mysql://localhost:3306/oasis_flyway_demo?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai' \
  java -jar oasis-admin/target/oasis-0.0.1-SNAPSHOT.jar
# 日志应出现: Successfully applied 1 migration to schema `oasis_flyway_demo`, now at version v1

# 旧库兼容：先导入现有 schema，再启动，应看到 baseline 且 V1 被跳过
```

查看迁移历史：

```sql
SELECT installed_rank, version, description, type, success
FROM flyway_schema_history ORDER BY installed_rank;
```

## 回滚策略

社区版 Flyway 不支持自动 undo。回滚 = 数据备份恢复 + 代码回退；
如只需撤销某次 DDL，编写一个方向相反的新迁移（如 `V5__drop_job_tag.sql`）向前修复。
