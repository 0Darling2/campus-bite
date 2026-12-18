-- ============================================================
-- 校园点餐平台 · 领域数据换皮
-- 策略：保留黑马点评原表结构（tb_shop / tb_voucher ...），
--       仅替换领域数据为「高校食堂档口 + 套餐 + 学生评价」。
--       原 hmdp.sql 不动，本脚本在独立库 campus_db 执行。
-- ============================================================
CREATE DATABASE IF NOT EXISTS campus_db DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE campus_db;

-- 复用原库表结构（11 张表），不改动任何字段定义
DROP TABLE IF EXISTS tb_blog_comments;
DROP TABLE IF EXISTS tb_blog;
DROP TABLE IF EXISTS tb_seckill_voucher;
DROP TABLE IF EXISTS tb_voucher;
DROP TABLE IF EXISTS tb_voucher_order;
DROP TABLE IF EXISTS tb_follow;
DROP TABLE IF EXISTS tb_sign;
DROP TABLE IF EXISTS tb_user_info;
DROP TABLE IF EXISTS tb_user;
DROP TABLE IF EXISTS tb_shop;
DROP TABLE IF EXISTS tb_shop_type;

CREATE TABLE `tb_shop_type` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '档口分类id',
  `name` varchar(32) DEFAULT NULL COMMENT '分类名，如 中餐/面食/轻食',
  `icon` varchar(255) DEFAULT NULL,
  `sort` int unsigned DEFAULT NULL,
  `create_time` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB AUTO_INCREMENT=9 DEFAULT CHARSET=utf8mb4 COMMENT='档口分类表';

INSERT INTO `tb_shop_type` VALUES
(1,'中餐热菜','/types/zhongcan.png',1,NOW(),NOW()),
(2,'面食粉类','/types/mianshi.png',2,NOW(),NOW()),
(3,'轻食沙拉','/types/qingshi.png',3,NOW(),NOW()),
(4,'饮品甜点','/types/yinpin.png',4,NOW(),NOW()),
(5,'小吃夜宵','/types/xiaochi.png',5,NOW(),NOW()),
(6,'清真食堂','/types/qingzhen.png',6,NOW(),NOW()),
(7,'教工餐厅','/types/jiaogong.png',7,NOW(),NOW()),
(8,'风味特色','/types/fengwei.png',8,NOW(),NOW());

CREATE TABLE `tb_shop` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '档口id',
  `name` varchar(128) NOT NULL COMMENT '档口名称',
  `type_id` bigint unsigned NOT NULL COMMENT '档口分类id',
  `images` varchar(1024) NOT NULL COMMENT '档口图片',
  `area` varchar(128) DEFAULT NULL COMMENT '所在食堂，如 一食堂/二食堂',
  `address` varchar(255) NOT NULL COMMENT '具体窗口位置',
  `x` double unsigned NOT NULL COMMENT '经度（校内坐标）',
  `y` double unsigned NOT NULL COMMENT '纬度（校内坐标）',
  `avg_price` bigint unsigned DEFAULT NULL COMMENT '人均消费（元）',
  `sold` int unsigned zerofill NOT NULL COMMENT '累计售出份数',
  `comments` int unsigned zerofill NOT NULL COMMENT '评价数',
  `score` int unsigned zerofill NOT NULL COMMENT '评分×10',
  `open_hours` varchar(32) DEFAULT NULL COMMENT '营业时间',
  `create_time` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `foreign_key_type` (`type_id`)
) ENGINE=InnoDB AUTO_INCREMENT=17 DEFAULT CHARSET=utf8mb4 COMMENT='食堂档口表（原商铺表换皮）';

INSERT INTO `tb_shop` VALUES
(1,'川香小炒（一食堂）',1,'https://images.unsplash.com/photo-1563245372-f21724e3856d?w=600','一食堂','一食堂二层 12 号窗口',120.149192,30.316078,18,0000004215,0000003035,46,'10:00-13:30,16:30-19:30',NOW(),NOW()),
(2,'兰州牛肉面（一食堂）',2,'https://images.unsplash.com/photo-1555126634-323283e090fa?w=600','一食堂','一食堂一层 03 号窗口',120.151505,30.333422,12,0000002160,0000001460,47,'06:30-20:00',NOW(),NOW()),
(3,'黄焖鸡米饭（二食堂）',1,'https://images.unsplash.com/photo-1606491956689-2ea866880c84?w=600','二食堂','二食堂一层 08 号窗口',120.151954,30.324970,16,0000012035,0000008045,45,'10:00-14:00,16:00-20:00',NOW(),NOW()),
(4,'轻食工坊（三食堂）',3,'https://images.unsplash.com/photo-1512621776951-a57141f2eefd?w=600','三食堂','三食堂一层 02 号窗口',120.146659,30.312742,22,0000013519,0000009529,48,'09:00-20:00',NOW(),NOW()),
(5,'蜜雪冰城（商业街）',4,'https://images.unsplash.com/photo-1551024506-0bccd828d307?w=600','商业街','学生商业街 S1-06',120.157780,30.310633,8,0000004125,0000002764,44,'09:00-22:00',NOW(),NOW()),
(6,'香辣拌饭（一食堂）',1,'https://images.unsplash.com/photo-1546069901-ba9599a7e63c?w=600','一食堂','一食堂二层 15 号窗口',120.148603,30.318618,15,0000009531,0000007324,46,'10:30-19:00',NOW(),NOW()),
(7,'武汉热干面（二食堂）',2,'https://images.unsplash.com/photo-1569718212165-3a8278d5f624?w=600','二食堂','二食堂一层 11 号窗口',120.124691,30.336819,10,0000002631,0000001320,45,'07:00-19:30',NOW(),NOW()),
(8,'日式便当（三食堂）',7,'https://images.unsplash.com/photo-1547592180-85f173990554?w=600','三食堂','三食堂二层 05 号窗口',120.150526,30.325231,20,0000002406,0000001206,47,'10:00-20:30',NOW(),NOW()),
(9,'新疆炒米粉（风味餐厅）',8,'https://images.unsplash.com/photo-1552611052-33e04de081de?w=600','风味餐厅','风味餐厅 07 号窗口',120.150598,30.325251,17,0000002763,0000001363,46,'10:00-21:00',NOW(),NOW()),
(10,'清真牛肉面（清真食堂）',6,'https://images.unsplash.com/photo-1569718212165-3a8278d5f624?w=600','清真食堂','清真食堂一层 01 号窗口',120.149093,30.324666,13,0000026891,0000000902,48,'07:00-20:00',NOW(),NOW()),
(11,'炸鸡汉堡（商业街）',5,'https://images.unsplash.com/photo-1568901346375-23c9450c58cd?w=600','商业街','学生商业街 S2-11',120.158530,30.310002,18,0000035977,0000005684,43,'10:00-23:00',NOW(),NOW()),
(12,'芋泥甜品铺（商业街）',4,'https://images.unsplash.com/photo-1551024506-0bccd828d307?w=600','商业街','学生商业街 S1-12',120.149830,30.312110,12,0000006444,0000000235,47,'11:00-22:00',NOW(),NOW()),
(13,'麻辣香锅（二食堂）',1,'https://images.unsplash.com/photo-1607330289024-1535c6b4e1c1?w=600','二食堂','二食堂二层 20 号窗口',120.130453,30.327655,21,0000018997,0000001857,45,'10:00-20:00',NOW(),NOW()),
(14,'烤肉饭（一食堂）',8,'https://images.unsplash.com/photo-1529042410759-befb1204b468?w=600','一食堂','一食堂一层 18 号窗口',120.128958,30.337252,19,0000017771,0000000685,46,'10:00-19:30',NOW(),NOW()),
(15,'超级碗沙拉（三食堂）',3,'https://images.unsplash.com/photo-1540420773420-3366772f4999?w=600','三食堂','三食堂一层 04 号窗口',120.140000,30.320000,24,0000009881,0000004521,49,'09:30-20:00',NOW(),NOW()),
(16,'砂锅粉面（风味餐厅）',2,'https://images.unsplash.com/photo-1569718212165-3a8278d5f624?w=600','风味餐厅','风味餐厅 12 号窗口',120.145000,30.315000,14,0000011200,0000006120,44,'08:00-21:00',NOW(),NOW());

CREATE TABLE `tb_voucher` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '套餐id',
  `shop_id` bigint unsigned NOT NULL COMMENT '档口id',
  `title` varchar(255) NOT NULL COMMENT '套餐标题',
  `sub_title` varchar(255) DEFAULT NULL COMMENT '副标题',
  `rules` varchar(512) DEFAULT NULL COMMENT '使用规则',
  `pay_value` bigint NOT NULL COMMENT '支付金额（分）',
  `actual_value` bigint NOT NULL COMMENT '抵扣金额（分）',
  `type` tinyint NOT NULL DEFAULT 0 COMMENT '0=普通套餐 1=秒杀套餐',
  `status` tinyint NOT NULL DEFAULT 1 COMMENT '状态',
  `create_time` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB AUTO_INCREMENT=17 DEFAULT CHARSET=utf8mb4 COMMENT='套餐表（原优惠券表换皮）';

INSERT INTO `tb_voucher` VALUES
(1,1,'川香小炒双人套餐','两荤一素+米饭','限堂食 10:00-19:30',1800,2800,0,1,NOW(),NOW()),
(2,2,'牛肉面+卤蛋套餐','经典牛肉面加卤蛋','限堂食',1500,2000,0,1,NOW(),NOW()),
(3,3,'黄焖鸡单人套餐','中份黄焖鸡+米饭+饮料','限堂食',1600,2200,0,1,NOW(),NOW()),
(4,4,'轻食减脂套餐','鸡胸沙拉+无糖酸奶','可外带',2200,3000,0,1,NOW(),NOW()),
(5,5,'第二杯半价券','任意饮品第二杯半价','限商业街门店',800,1600,0,1,NOW(),NOW()),
(6,6,'香辣拌饭加量套餐','大份拌饭+溏心蛋','限堂食',1700,2400,0,1,NOW(),NOW()),
(7,7,'热干面+豆奶早餐','热干面加豆奶','仅早餐时段',900,1300,0,1,NOW(),NOW()),
(8,8,'日式便当午市套餐','照烧鸡腿便当+味增汤','11:00-14:00',2000,2800,0,1,NOW(),NOW()),
(9,9,'炒米粉微辣套餐','新疆炒米粉+馕','限堂食',1600,2100,0,1,NOW(),NOW()),
(10,10,'清真牛肉面套餐','牛肉面+牛肉饼','限清真食堂',1400,1900,0,1,NOW(),NOW()),
(11,11,'炸鸡单人桶','香辣鸡翅+薯条+可乐','可外带',1900,2600,0,1,NOW(),NOW()),
(12,12,'甜品组合券','芋泥波波+双皮奶','限商业街',1200,1800,0,1,NOW(),NOW()),
(13,13,'麻辣香锅双人餐','荤素任选+米饭两份','限堂食',2800,3800,0,1,NOW(),NOW()),
(14,14,'烤肉饭+饮料','招牌烤肉饭+冰镇饮料','限堂食',1800,2400,0,1,NOW(),NOW()),
(15,15,'超级碗低卡套餐','藜麦碗+水果杯','可外带',2500,3200,0,1,NOW(),NOW()),
(16,16,'砂锅粉面加料套餐','砂锅粉+卤蛋+青菜','限堂食',1300,1800,0,1,NOW(),NOW());

CREATE TABLE `tb_seckill_voucher` (
  `voucher_id` bigint unsigned NOT NULL COMMENT '秒杀套餐id',
  `stock` int NOT NULL COMMENT '库存份数',
  `create_time` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `begin_time` timestamp NOT NULL DEFAULT '2020-01-01 00:00:00',
  `end_time` timestamp NOT NULL DEFAULT '2035-01-01 00:00:00',
  `update_time` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`voucher_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='秒杀套餐表（原秒杀券表换皮）';

-- 三个秒杀套餐：低库存便于演示抢购与防超卖
INSERT INTO `tb_seckill_voucher` VALUES
(1,20,NOW(),'2020-01-01 00:00:00','2035-01-01 00:00:00',NOW()),
(3,10,NOW(),'2020-01-01 00:00:00','2035-01-01 00:00:00',NOW()),
(11,5,NOW(),'2020-01-01 00:00:00','2035-01-01 00:00:00',NOW());

-- 秒杀套餐需 type=1，更新对应 vouchers
UPDATE `tb_voucher` SET `type`=1 WHERE `id` IN (1,3,11);

-- 订单表保持与原库结构完全一致，直接复制（避免字段遗漏导致 MyBatis-Plus 查询报错）
CREATE TABLE `tb_voucher_order` LIKE `dingping`.`tb_voucher_order`;

CREATE TABLE `tb_user` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT,
  `phone` varchar(32) NOT NULL COMMENT '手机号',
  `password` varchar(64) DEFAULT NULL,
  `nick_name` varchar(64) DEFAULT NULL COMMENT '昵称',
  `icon` varchar(255) DEFAULT NULL,
  `create_time` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uniq_phone` (`phone`)
) ENGINE=InnoDB AUTO_INCREMENT=1006 DEFAULT CHARSET=utf8mb4 COMMENT='学生用户表';

-- 复制原库 1005 个测试用户（登录压测用），昵称换成学生风格
INSERT INTO `tb_user` (id, phone, password, nick_name, icon, create_time, update_time)
SELECT id, phone, password,
       CONCAT('同学', LPAD(id, 4, '0')),
       icon, create_time, update_time
FROM dingping.tb_user;

-- 用户扩展信息表保持与原库结构完全一致，直接复制
CREATE TABLE `tb_user_info` LIKE `dingping`.`tb_user_info`;
INSERT INTO `tb_user_info` SELECT * FROM `dingping`.`tb_user_info`;

-- 签到表结构保持与原库一致（字段含 is_backup / date 等，直接复制）
CREATE TABLE `tb_sign` LIKE `dingping`.`tb_sign`;

CREATE TABLE `tb_blog` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT,
  `shop_id` bigint unsigned NOT NULL COMMENT '档口id',
  `user_id` bigint unsigned NOT NULL COMMENT '学生id',
  `title` varchar(255) DEFAULT NULL COMMENT '探店标题',
  `images` varchar(2048) DEFAULT NULL,
  `content` text COMMENT '评价内容',
  `liked` int DEFAULT NULL COMMENT '点赞数',
  `comments` int DEFAULT NULL,
  `create_time` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB AUTO_INCREMENT=8 DEFAULT CHARSET=utf8mb4 COMMENT='校园探店评价表（原博客表换皮）';

INSERT INTO `tb_blog` (id, shop_id, user_id, title, images, content, liked, comments, create_time, update_time) VALUES
(1,1,1001,'一食堂藏在二层的宝藏小炒','https://images.unsplash.com/photo-1563245372-f21724e3856d?w=600','下课赶来刚好不用排队，鱼香肉丝锅气十足，人均18能吃到撑，强烈推荐给赶due的同学！',328,45,NOW(),NOW()),
(2,3,1002,'黄焖鸡还是记忆里的味道','https://images.unsplash.com/photo-1606491956689-2ea866880c84?w=600','二食堂的老牌子，中份够两个人吃，米饭免费续，性价比天花板。',256,38,NOW(),NOW()),
(3,4,1003,'减脂期也能吃的轻食碗','https://images.unsplash.com/photo-1512621776951-a57141f2eefd?w=600','鸡胸肉不柴，藜麦碗配料很足，健身房回来的最佳选择，就是价格稍贵。',189,22,NOW(),NOW()),
(4,5,1004,'四块钱的快乐谁懂','https://images.unsplash.com/photo-1551024506-0bccd828d307?w=600','商业街蜜雪冰城，四块钱的柠檬水续命，第二杯半价券很香。',312,56,NOW(),NOW()),
(5,13,1005,'麻辣香锅自选真的会上瘾','https://images.unsplash.com/photo-1607330289024-1535c6b4e1c1?w=600','二食堂二层，荤素任选，建议微辣，米饭免费续，两个人五十搞定。',401,67,NOW(),NOW()),
(6,9,1006,'新疆炒米粉辣得过瘾','https://images.unsplash.com/photo-1552611052-33e04de081de?w=600','风味餐厅这家米粉够劲，配馕一起吃绝了，不能吃辣慎点。',167,19,NOW(),NOW()),
(7,16,1007,'砂锅粉面冬天必吃','https://images.unsplash.com/photo-1569718212165-3a8278d5f624?w=600','热腾腾的砂锅，汤底很鲜，早八前来一碗暖一整天。',203,31,NOW(),NOW());

-- 评论表结构保持与原库一致（字段含 parent_id / answer_id / liked 等，直接复制）
CREATE TABLE `tb_blog_comments` LIKE `dingping`.`tb_blog_comments`;
INSERT INTO `tb_blog_comments` (user_id, blog_id, parent_id, answer_id, content, liked, status) VALUES
(1002,1,0,0,'同款！每次考试周都来吃',12,1),
(1003,1,0,0,'二楼太难找了哈哈哈',8,1),
(1004,5,0,0,'四块钱还要什么自行车',15,1);

CREATE TABLE `tb_follow` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT,
  `user_id` bigint unsigned NOT NULL,
  `follow_user_id` bigint unsigned NOT NULL,
  `create_time` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
INSERT INTO `tb_follow` (user_id, follow_user_id) VALUES
(1001,1002),(1001,1003),(1002,1003),(1003,1004),(1004,1001),(1005,1001),(1006,1002);

-- 验证
SELECT '档口数' AS item, COUNT(*) AS cnt FROM tb_shop
UNION ALL SELECT '套餐数', COUNT(*) FROM tb_voucher
UNION ALL SELECT '秒杀套餐', COUNT(*) FROM tb_seckill_voucher
UNION ALL SELECT '学生数', COUNT(*) FROM tb_user
UNION ALL SELECT '探店评价', COUNT(*) FROM tb_blog;
