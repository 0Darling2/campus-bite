-- 校园食刻 Phase D2：catalog-service 独立 schema（campus_catalog）建表 + 种子数据
-- 由原 campus_db 按表归属迁移：tb_shop / tb_shop_type / tb_dish / tb_voucher / tb_seckill_voucher / tb_blog / tb_blog_comments
CREATE DATABASE IF NOT EXISTS campus_catalog DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE campus_catalog;


/*!40101 SET @OLD_CHARACTER_SET_CLIENT=@@CHARACTER_SET_CLIENT */;
/*!40101 SET @OLD_CHARACTER_SET_RESULTS=@@CHARACTER_SET_RESULTS */;
/*!40101 SET @OLD_COLLATION_CONNECTION=@@COLLATION_CONNECTION */;
/*!50503 SET NAMES utf8mb4 */;
/*!40103 SET @OLD_TIME_ZONE=@@TIME_ZONE */;
/*!40103 SET TIME_ZONE='+00:00' */;
/*!40014 SET @OLD_UNIQUE_CHECKS=@@UNIQUE_CHECKS, UNIQUE_CHECKS=0 */;
/*!40014 SET @OLD_FOREIGN_KEY_CHECKS=@@FOREIGN_KEY_CHECKS, FOREIGN_KEY_CHECKS=0 */;
/*!40101 SET @OLD_SQL_MODE=@@SQL_MODE, SQL_MODE='NO_AUTO_VALUE_ON_ZERO' */;
/*!40111 SET @OLD_SQL_NOTES=@@SQL_NOTES, SQL_NOTES=0 */;
DROP TABLE IF EXISTS `tb_shop`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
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
  `sold` int(10) unsigned zerofill NOT NULL COMMENT '累计售出份数',
  `comments` int(10) unsigned zerofill NOT NULL COMMENT '评价数',
  `score` int(10) unsigned zerofill NOT NULL COMMENT '评分×10',
  `open_hours` varchar(32) DEFAULT NULL COMMENT '营业时间',
  `create_time` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `foreign_key_type` (`type_id`)
) ENGINE=InnoDB AUTO_INCREMENT=17 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='食堂档口表（原商铺表换皮）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40000 ALTER TABLE `tb_shop` DISABLE KEYS */;
INSERT INTO `tb_shop` VALUES (1,'川香小炒（一食堂）',1,'https://images.unsplash.com/photo-1563245372-f21724e3856d?w=600','一食堂','一食堂二层 12 号窗口',120.149192,30.316078,18,0000004215,0000003035,0000000046,'10:00-13:30,16:30-19:30','2026-12-16 09:32:43','2026-12-16 09:32:43'),(2,'兰州牛肉面（一食堂）',2,'https://images.unsplash.com/photo-1555126634-323283e090fa?w=600','一食堂','一食堂一层 03 号窗口',120.151505,30.333422,12,0000002160,0000001460,0000000047,'06:30-20:00','2026-12-16 09:32:43','2026-12-16 09:32:43'),(3,'黄焖鸡米饭（二食堂）',1,'https://images.unsplash.com/photo-1606491956689-2ea866880c84?w=600','二食堂','二食堂一层 08 号窗口',120.151954,30.32497,16,0000012035,0000008045,0000000045,'10:00-14:00,16:00-20:00','2026-12-16 09:32:43','2026-12-16 09:32:43'),(4,'轻食工坊（三食堂）',3,'https://images.unsplash.com/photo-1512621776951-a57141f2eefd?w=600','三食堂','三食堂一层 02 号窗口',120.146659,30.312742,22,0000013519,0000009529,0000000048,'09:00-20:00','2026-12-16 09:32:43','2026-12-16 09:32:43'),(5,'蜜雪冰城（商业街）',4,'https://images.unsplash.com/photo-1551024506-0bccd828d307?w=600','商业街','学生商业街 S1-06',120.15778,30.310633,8,0000004125,0000002764,0000000044,'09:00-22:00','2026-12-16 09:32:43','2026-12-16 09:32:43'),(6,'香辣拌饭（一食堂）',1,'https://images.unsplash.com/photo-1546069901-ba9599a7e63c?w=600','一食堂','一食堂二层 15 号窗口',120.148603,30.318618,15,0000009531,0000007324,0000000046,'10:30-19:00','2026-12-16 09:32:43','2026-12-16 09:32:43'),(7,'武汉热干面（二食堂）',2,'https://images.unsplash.com/photo-1569718212165-3a8278d5f624?w=600','二食堂','二食堂一层 11 号窗口',120.124691,30.336819,10,0000002631,0000001320,0000000045,'07:00-19:30','2026-12-16 09:32:43','2026-12-16 09:32:43'),(8,'日式便当（三食堂）',7,'https://images.unsplash.com/photo-1547592180-85f173990554?w=600','三食堂','三食堂二层 05 号窗口',120.150526,30.325231,20,0000002406,0000001206,0000000047,'10:00-20:30','2026-12-16 09:32:43','2026-12-16 09:32:43'),(9,'新疆炒米粉（风味餐厅）',8,'https://images.unsplash.com/photo-1552611052-33e04de081de?w=600','风味餐厅','风味餐厅 07 号窗口',120.150598,30.325251,17,0000002763,0000001363,0000000046,'10:00-21:00','2026-12-16 09:32:43','2026-12-16 09:32:43'),(10,'清真牛肉面（清真食堂）',6,'https://images.unsplash.com/photo-1569718212165-3a8278d5f624?w=600','清真食堂','清真食堂一层 01 号窗口',120.149093,30.324666,13,0000026891,0000000902,0000000048,'07:00-20:00','2026-12-16 09:32:43','2026-12-16 09:32:43'),(11,'炸鸡汉堡（商业街）',5,'https://images.unsplash.com/photo-1568901346375-23c9450c58cd?w=600','商业街','学生商业街 S2-11',120.15853,30.310002,18,0000035977,0000005684,0000000043,'10:00-23:00','2026-12-16 09:32:43','2026-12-16 09:32:43'),(12,'芋泥甜品铺（商业街）',4,'https://images.unsplash.com/photo-1551024506-0bccd828d307?w=600','商业街','学生商业街 S1-12',120.14983,30.31211,12,0000006444,0000000235,0000000047,'11:00-22:00','2026-12-16 09:32:43','2026-12-16 09:32:43'),(13,'麻辣香锅（二食堂）',1,'https://images.unsplash.com/photo-1607330289024-1535c6b4e1c1?w=600','二食堂','二食堂二层 20 号窗口',120.130453,30.327655,21,0000018997,0000001857,0000000045,'10:00-20:00','2026-12-16 09:32:43','2026-12-16 09:32:43'),(14,'烤肉饭（一食堂）',8,'https://images.unsplash.com/photo-1529042410759-befb1204b468?w=600','一食堂','一食堂一层 18 号窗口',120.128958,30.337252,19,0000017771,0000000685,0000000046,'10:00-19:30','2026-12-16 09:32:43','2026-12-16 09:32:43'),(15,'超级碗沙拉（三食堂）',3,'https://images.unsplash.com/photo-1540420773420-3366772f4999?w=600','三食堂','三食堂一层 04 号窗口',120.14,30.32,24,0000009881,0000004521,0000000049,'09:30-20:00','2026-12-16 09:32:43','2026-12-16 09:32:43'),(16,'砂锅粉面（风味餐厅）',2,'https://images.unsplash.com/photo-1569718212165-3a8278d5f624?w=600','风味餐厅','风味餐厅 12 号窗口',120.145,30.315,14,0000011200,0000006120,0000000044,'08:00-21:00','2026-12-16 09:32:43','2026-12-16 09:32:43');
/*!40000 ALTER TABLE `tb_shop` ENABLE KEYS */;
DROP TABLE IF EXISTS `tb_shop_type`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `tb_shop_type` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '档口分类id',
  `name` varchar(32) DEFAULT NULL COMMENT '分类名，如 中餐/面食/轻食',
  `icon` varchar(255) DEFAULT NULL,
  `sort` int unsigned DEFAULT NULL,
  `create_time` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB AUTO_INCREMENT=9 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='档口分类表';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40000 ALTER TABLE `tb_shop_type` DISABLE KEYS */;
INSERT INTO `tb_shop_type` VALUES (1,'中餐热菜','/types/zhongcan.png',1,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(2,'面食粉类','/types/mianshi.png',2,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(3,'轻食沙拉','/types/qingshi.png',3,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(4,'饮品甜点','/types/yinpin.png',4,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(5,'小吃夜宵','/types/xiaochi.png',5,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(6,'清真食堂','/types/qingzhen.png',6,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(7,'教工餐厅','/types/jiaogong.png',7,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(8,'风味特色','/types/fengwei.png',8,'2026-12-16 09:32:43','2026-12-16 09:32:43');
/*!40000 ALTER TABLE `tb_shop_type` ENABLE KEYS */;
DROP TABLE IF EXISTS `tb_dish`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `tb_dish` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT,
  `shop_id` bigint unsigned NOT NULL COMMENT '租户/档口ID',
  `name` varchar(128) NOT NULL,
  `price` bigint NOT NULL COMMENT '价格(分)',
  `category_id` int NOT NULL,
  `spicy_level` tinyint NOT NULL DEFAULT '0' COMMENT '0不辣 1微辣 2中辣 3特辣',
  `is_halal` tinyint NOT NULL DEFAULT '0',
  `allergens` varchar(255) DEFAULT NULL,
  `ingredients` varchar(512) DEFAULT NULL,
  `meal_period` varchar(64) DEFAULT NULL,
  `description` varchar(512) DEFAULT NULL,
  `status` tinyint NOT NULL DEFAULT '1' COMMENT '1在售 0下架',
  `stock` int NOT NULL DEFAULT '999',
  `create_time` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_shop` (`shop_id`),
  KEY `idx_shop_status` (`shop_id`,`status`),
  KEY `idx_price` (`price`),
  KEY `idx_category` (`category_id`)
) ENGINE=InnoDB AUTO_INCREMENT=51 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='菜品知识库(租户隔离)';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40000 ALTER TABLE `tb_dish` DISABLE KEYS */;
INSERT INTO `tb_dish` VALUES (1,1,'鱼香肉丝盖饭',1200,1,2,0,NULL,'猪肉,木耳,胡萝卜,青椒','lunch,dinner','酸甜微辣，川味下饭经典，米饭可免费续',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(2,1,'麻婆豆腐',900,1,3,0,'大豆','嫩豆腐,牛肉末,花椒,郫县豆瓣','lunch,dinner','麻辣鲜香，花椒味突出，配米饭最佳',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(3,1,'宫保鸡丁',1400,1,2,0,'花生','鸡腿肉,花生米,干辣椒','lunch,dinner','糊辣荔枝口，含花生，微辣带甜',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(4,2,'兰州牛肉面',1500,2,0,0,'小麦','牛骨汤,拉面,牛肉片,香菜,蒜苗','breakfast,lunch,dinner','一清二白三红四绿，汤头清爽不辣，可备注免香菜',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(5,2,'牛肉拌面',1600,2,1,0,'小麦','拉面,牛肉片,辣子,黄瓜丝','lunch,dinner','干拌做法，微辣，夏天更开胃',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(6,2,'卤蛋',200,5,0,0,'蛋','鸡蛋,卤汁','breakfast,lunch,dinner','五香卤蛋，加面标配',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(7,3,'黄焖鸡米饭',1600,1,1,0,NULL,'鸡腿肉,香菇,青椒,土豆','lunch,dinner','酱香浓郁微辣，砂锅现焖，汤汁拌饭',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(8,3,'黄焖排骨',1900,1,1,0,'大豆','猪肋排,土豆,香菇','lunch,dinner','酱香带骨，比鸡更饱腹',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(9,3,'酸辣土豆丝',700,1,2,0,NULL,'土豆,干辣椒,醋','lunch,dinner','酸辣爽脆，素菜便宜量大',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(10,4,'鸡胸超级碗',1800,3,0,0,NULL,'鸡胸肉,藜麦,生菜,圣女果,油醋汁','lunch,dinner','高蛋白低脂，约450大卡，健身减脂首选',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(11,4,'牛油果沙拉',1600,3,0,0,NULL,'牛油果,混合生菜,玉米粒,酸奶酱','lunch,dinner','素食友好，富含不饱和脂肪酸',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(12,4,'低卡蔬菜卷',1200,3,0,0,'小麦','全麦饼皮,生菜,胡萝卜,鸡胸','breakfast,lunch','轻食便携，早八路上也能吃',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(13,5,'冰鲜柠檬水',400,4,0,0,NULL,'柠檬,纯净水,冰糖','lunch,dinner,night','四块钱的快乐，冰爽解腻',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(14,5,'珍珠奶茶',700,4,0,0,'乳制品','红茶,木薯珍珠,奶精','lunch,dinner,night','经典款，含乳制品，可去冰',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(15,5,'摩天脆脆',900,4,0,0,'乳制品,小麦','冰淇淋,华夫脆筒,巧克力酱','lunch,dinner,night','甜品向，含乳制品与麸质',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(16,6,'香辣拌饭',1300,1,2,0,NULL,'米饭,五花肉,辣酱,溏心蛋,蔬菜','lunch,dinner','韩式辣酱拌饭，中辣，溏心蛋是灵魂',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(17,6,'芝士烤肉饭',1700,1,1,0,'乳制品','米饭,烤肉,芝士,玉米','lunch,dinner','芝士拉丝，微辣偏甜口',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(18,6,'部队锅',2200,1,2,0,'大豆,小麦','午餐肉,年糕,泡菜,拉面,芝士','dinner,night','两人份更划算，含泡菜发酵酸辣',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(19,7,'武汉热干面',1000,2,1,0,'芝麻,小麦','碱水面,芝麻酱,萝卜丁,葱花','breakfast,lunch','芝麻酱浓香，微辣，早餐窗口常排队',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(20,7,'蛋酒',400,4,0,0,'蛋','米酒,鸡蛋,桂花','breakfast','热干面标配，温热甜口，含酒精微量',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(21,7,'三鲜豆皮',1200,5,0,0,'大豆,小麦','糯米,豆皮,鲜肉,鲜菇','breakfast,lunch','武汉过早经典，糯米扎实顶饱',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(22,8,'照烧鸡排便当',1800,1,0,0,'小麦','鸡排,照烧汁,米饭,西兰花','lunch,dinner','日式甜咸口，不辣，配菜每日换',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(23,8,'三文鱼刺身饭',2600,3,0,0,'鱼类','三文鱼,寿司饭,芥末,酱油','lunch,dinner','生冷向，含鱼类，芥末可单放',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(24,8,'味噌汤',300,4,0,0,'大豆','味噌,豆腐,海带,葱','lunch,dinner','含大豆，暖胃，便当加购价',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(25,9,'新疆炒米粉',1500,2,3,0,NULL,'米粉,鸡肉,芹菜,新疆辣皮子','lunch,dinner','特辣可选微辣，酱香浓，分量大',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(26,9,'大盘鸡拌面',2200,1,2,0,'小麦','鸡块,土豆,宽面,青椒','dinner,night','适合两人，中辣，宽面吸汁',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(27,9,'烤包子',600,5,0,0,'小麦','面皮,羊肉,洋葱','breakfast,lunch','现烤酥皮，清真可食，羊肉不膻',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(28,10,'清真牛肉面',1500,2,0,1,'小麦','牛骨清汤,拉面,牛肉,香菜','breakfast,lunch,dinner','清真认证，汤清味正，不辣',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(29,10,'手抓羊肉饭',2000,1,1,1,NULL,'羊肉,胡萝卜,洋葱,米饭','lunch,dinner','清真，微辣，羊肉软嫩',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(30,10,'盖碗茶',300,4,0,1,NULL,'茶叶,枸杞,红枣,冰糖','lunch,dinner','清真，甜香解腻',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(31,11,'香辣鸡腿堡',1300,5,2,0,'小麦,蛋','鸡腿肉,面包,生菜,沙拉酱','lunch,dinner,night','现炸鸡腿，中辣，含麸质与蛋',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(32,11,'薯条',600,5,0,0,NULL,'马铃薯,植物油','lunch,dinner,night','现炸咸香，素',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(33,11,'奥尔良烤翅',1200,5,1,0,NULL,'鸡翅,奥尔良腌料','lunch,dinner,night','微辣带甜，两份更划算',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(34,12,'芋泥啵啵杯',1100,4,0,0,'乳制品','芋泥,鲜奶,木薯啵啵','lunch,dinner','绵密芋香，含乳制品，可少糖',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(35,12,'杨枝甘露',1300,4,0,0,'芒果,乳制品','芒果,西柚,椰浆,西米','lunch,dinner','含芒果与乳制品，冰爽果香',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(36,12,'双皮奶',800,4,0,0,'乳制品,蛋','鲜奶,蛋清,红豆','lunch,dinner','含乳制品与蛋，温热或冰镇',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(37,13,'麻辣香锅',2400,1,3,0,NULL,'自选荤素,干辣椒,花椒,豆瓣','lunch,dinner,night','按份计价，特辣，可备注少油少辣',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(38,13,'酱香锅',2200,1,0,0,'大豆','自选荤素,甜面酱','lunch,dinner','不辣版，含大豆酱',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(39,13,'酸辣粉',1000,2,2,0,NULL,'红薯粉,酸醋,花生,香菜','lunch,dinner','酸辣开胃，含花生，可免香菜',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(40,14,'炭火烤肉饭',1800,1,1,0,NULL,'猪五花,米饭,生菜,蒜片','lunch,dinner','炭火香，微辣，肉量足',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(41,14,'黑椒牛柳饭',1900,1,1,0,NULL,'牛柳,黑椒汁,洋葱,米饭','lunch,dinner','黑椒辛香，微辣，不甜',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(42,14,'泡菜汤',900,4,2,0,'大豆','泡菜,豆腐,猪肉,年糕','lunch,dinner','含大豆，酸辣暖胃',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(43,15,'凯撒鸡胸沙拉',1700,3,0,0,'蛋,乳制品,小麦','罗马生菜,鸡胸,帕玛森,面包丁','lunch,dinner','含蛋奶麸质，凯撒酱可单放',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(44,15,'三文鱼牛油果碗',2800,3,0,0,'鱼类','三文鱼,牛油果,糙米,海苔','lunch,dinner','含鱼类，优质脂肪，高蛋白',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(45,15,'鲜榨橙汁',700,4,0,0,NULL,'鲜橙','breakfast,lunch','无添加，维C，纯素',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(46,16,'砂锅牛肉粉',1600,2,1,0,'小麦','红薯粉,牛肉,骨汤,青菜','lunch,dinner','汤热粉滑，微辣，冬天最暖',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(47,16,'酸汤肥牛粉',1800,2,2,0,NULL,'肥牛,金汤,粉丝,金针菇','lunch,dinner','酸辣开胃，中辣，汤都能喝',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58'),(48,16,'砂锅豆腐煲',1100,1,0,0,'大豆','嫩豆腐,香菇,白菜,粉丝','lunch,dinner','含大豆，不辣，素菜也能吃饱',1,999,'2026-12-16 11:32:58','2026-12-16 11:32:58');
/*!40000 ALTER TABLE `tb_dish` ENABLE KEYS */;
DROP TABLE IF EXISTS `tb_voucher`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `tb_voucher` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '套餐id',
  `shop_id` bigint unsigned NOT NULL COMMENT '档口id',
  `title` varchar(255) NOT NULL COMMENT '套餐标题',
  `sub_title` varchar(255) DEFAULT NULL COMMENT '副标题',
  `rules` varchar(512) DEFAULT NULL COMMENT '使用规则',
  `pay_value` bigint NOT NULL COMMENT '支付金额（分）',
  `actual_value` bigint NOT NULL COMMENT '抵扣金额（分）',
  `type` tinyint NOT NULL DEFAULT '0' COMMENT '0=普通套餐 1=秒杀套餐',
  `status` tinyint NOT NULL DEFAULT '1' COMMENT '状态',
  `create_time` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB AUTO_INCREMENT=17 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='套餐表（原优惠券表换皮）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40000 ALTER TABLE `tb_voucher` DISABLE KEYS */;
INSERT INTO `tb_voucher` VALUES (1,1,'川香小炒双人套餐','两荤一素+米饭','限堂食 10:00-19:30',1800,2800,1,1,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(2,2,'牛肉面+卤蛋套餐','经典牛肉面加卤蛋','限堂食',1500,2000,0,1,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(3,3,'黄焖鸡单人套餐','中份黄焖鸡+米饭+饮料','限堂食',1600,2200,1,1,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(4,4,'轻食减脂套餐','鸡胸沙拉+无糖酸奶','可外带',2200,3000,0,1,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(5,5,'第二杯半价券','任意饮品第二杯半价','限商业街门店',800,1600,0,1,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(6,6,'香辣拌饭加量套餐','大份拌饭+溏心蛋','限堂食',1700,2400,0,1,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(7,7,'热干面+豆奶早餐','热干面加豆奶','仅早餐时段',900,1300,0,1,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(8,8,'日式便当午市套餐','照烧鸡腿便当+味增汤','11:00-14:00',2000,2800,0,1,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(9,9,'炒米粉微辣套餐','新疆炒米粉+馕','限堂食',1600,2100,0,1,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(10,10,'清真牛肉面套餐','牛肉面+牛肉饼','限清真食堂',1400,1900,0,1,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(11,11,'炸鸡单人桶','香辣鸡翅+薯条+可乐','可外带',1900,2600,1,1,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(12,12,'甜品组合券','芋泥波波+双皮奶','限商业街',1200,1800,0,1,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(13,13,'麻辣香锅双人餐','荤素任选+米饭两份','限堂食',2800,3800,0,1,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(14,14,'烤肉饭+饮料','招牌烤肉饭+冰镇饮料','限堂食',1800,2400,0,1,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(15,15,'超级碗低卡套餐','藜麦碗+水果杯','可外带',2500,3200,0,1,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(16,16,'砂锅粉面加料套餐','砂锅粉+卤蛋+青菜','限堂食',1300,1800,0,1,'2026-12-16 09:32:43','2026-12-16 09:32:43');
/*!40000 ALTER TABLE `tb_voucher` ENABLE KEYS */;
DROP TABLE IF EXISTS `tb_seckill_voucher`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `tb_seckill_voucher` (
  `voucher_id` bigint unsigned NOT NULL COMMENT '秒杀套餐id',
  `stock` int NOT NULL COMMENT '库存份数',
  `create_time` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `begin_time` timestamp NOT NULL DEFAULT '2019-12-31 16:00:00',
  `end_time` timestamp NOT NULL DEFAULT '2034-12-31 16:00:00',
  `update_time` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`voucher_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='秒杀套餐表（原秒杀券表换皮）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40000 ALTER TABLE `tb_seckill_voucher` DISABLE KEYS */;
INSERT INTO `tb_seckill_voucher` VALUES (1,19,'2026-12-16 09:32:43','2019-12-31 16:00:00','2034-12-31 16:00:00','2026-12-16 09:32:51'),(3,10,'2026-12-16 09:32:43','2019-12-31 16:00:00','2034-12-31 16:00:00','2026-12-16 09:32:43'),(11,5,'2026-12-16 09:32:43','2019-12-31 16:00:00','2034-12-31 16:00:00','2026-12-16 09:32:43');
/*!40000 ALTER TABLE `tb_seckill_voucher` ENABLE KEYS */;
DROP TABLE IF EXISTS `tb_blog`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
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
) ENGINE=InnoDB AUTO_INCREMENT=8 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='校园探店评价表（原博客表换皮）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40000 ALTER TABLE `tb_blog` DISABLE KEYS */;
INSERT INTO `tb_blog` VALUES (1,1,1001,'一食堂藏在二层的宝藏小炒','https://images.unsplash.com/photo-1563245372-f21724e3856d?w=600','下课赶来刚好不用排队，鱼香肉丝锅气十足，人均18能吃到撑，强烈推荐给赶due的同学！',328,45,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(2,3,1002,'黄焖鸡还是记忆里的味道','https://images.unsplash.com/photo-1606491956689-2ea866880c84?w=600','二食堂的老牌子，中份够两个人吃，米饭免费续，性价比天花板。',256,38,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(3,4,1003,'减脂期也能吃的轻食碗','https://images.unsplash.com/photo-1512621776951-a57141f2eefd?w=600','鸡胸肉不柴，藜麦碗配料很足，健身房回来的最佳选择，就是价格稍贵。',189,22,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(4,5,1004,'四块钱的快乐谁懂','https://images.unsplash.com/photo-1551024506-0bccd828d307?w=600','商业街蜜雪冰城，四块钱的柠檬水续命，第二杯半价券很香。',312,56,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(5,13,1005,'麻辣香锅自选真的会上瘾','https://images.unsplash.com/photo-1607330289024-1535c6b4e1c1?w=600','二食堂二层，荤素任选，建议微辣，米饭免费续，两个人五十搞定。',401,67,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(6,9,1006,'新疆炒米粉辣得过瘾','https://images.unsplash.com/photo-1552611052-33e04de081de?w=600','风味餐厅这家米粉够劲，配馕一起吃绝了，不能吃辣慎点。',167,19,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(7,16,1007,'砂锅粉面冬天必吃','https://images.unsplash.com/photo-1569718212165-3a8278d5f624?w=600','热腾腾的砂锅，汤底很鲜，早八前来一碗暖一整天。',203,31,'2026-12-16 09:32:43','2026-12-16 09:32:43');
/*!40000 ALTER TABLE `tb_blog` ENABLE KEYS */;
DROP TABLE IF EXISTS `tb_blog_comments`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `tb_blog_comments` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键',
  `user_id` bigint unsigned NOT NULL COMMENT '用户id',
  `blog_id` bigint unsigned NOT NULL COMMENT '探店id',
  `parent_id` bigint unsigned NOT NULL COMMENT '关联的1级评论id，如果是一级评论，则值为0',
  `answer_id` bigint unsigned NOT NULL COMMENT '回复的评论id',
  `content` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '回复的内容',
  `liked` int unsigned DEFAULT NULL COMMENT '点赞数',
  `status` tinyint unsigned DEFAULT NULL COMMENT '状态，0：正常，1：被举报，2：禁止查看',
  `create_time` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`) USING BTREE
) ENGINE=InnoDB AUTO_INCREMENT=4 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci ROW_FORMAT=COMPACT;
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40000 ALTER TABLE `tb_blog_comments` DISABLE KEYS */;
INSERT INTO `tb_blog_comments` VALUES (1,1002,1,0,0,'同款！每次考试周都来吃',12,1,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(2,1003,1,0,0,'二楼太难找了哈哈哈',8,1,'2026-12-16 09:32:43','2026-12-16 09:32:43'),(3,1004,5,0,0,'四块钱还要什么自行车',15,1,'2026-12-16 09:32:43','2026-12-16 09:32:43');
/*!40000 ALTER TABLE `tb_blog_comments` ENABLE KEYS */;
/*!40103 SET TIME_ZONE=@OLD_TIME_ZONE */;

/*!40101 SET SQL_MODE=@OLD_SQL_MODE */;
/*!40014 SET FOREIGN_KEY_CHECKS=@OLD_FOREIGN_KEY_CHECKS */;
/*!40014 SET UNIQUE_CHECKS=@OLD_UNIQUE_CHECKS */;
/*!40101 SET CHARACTER_SET_CLIENT=@OLD_CHARACTER_SET_CLIENT */;
/*!40101 SET CHARACTER_SET_RESULTS=@OLD_CHARACTER_SET_RESULTS */;
/*!40101 SET COLLATION_CONNECTION=@OLD_COLLATION_CONNECTION */;
/*!40111 SET SQL_NOTES=@OLD_SQL_NOTES */;

