-- D1 基础骨架：为后续服务拆分预留独立 schema。
-- 现有完整表结构与种子数据仍在 campus_db（由旧单体过渡使用），
-- 各服务 schema 的表迁移与种子在 D2/D3 阶段补充（campus_user.sql / campus_catalog.sql / ...）。
CREATE DATABASE IF NOT EXISTS campus_db      DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE DATABASE IF NOT EXISTS campus_user    DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE DATABASE IF NOT EXISTS campus_catalog DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE DATABASE IF NOT EXISTS campus_order   DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE DATABASE IF NOT EXISTS campus_seckill DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
