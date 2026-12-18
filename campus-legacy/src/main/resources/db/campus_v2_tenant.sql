-- 校园点餐 V2：多租户隔离 + 菜品知识库（幂等，可重复执行）
USE campus_db;

-- 1. 用户表加角色与租户归属（幂等）
SET @sql := (SELECT IF(COUNT(*)=0, "ALTER TABLE tb_user ADD COLUMN role TINYINT NOT NULL DEFAULT 0 COMMENT '0学生 1商家 2管理员'", "SELECT 1") FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='campus_db' AND TABLE_NAME='tb_user' AND COLUMN_NAME='role');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;
SET @sql := (SELECT IF(COUNT(*)=0, "ALTER TABLE tb_user ADD COLUMN shop_id BIGINT UNSIGNED NULL COMMENT '商家归属档口(租户ID)'", "SELECT 1") FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='campus_db' AND TABLE_NAME='tb_user' AND COLUMN_NAME='shop_id');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;
SET @sql := (SELECT IF(COUNT(*)=0, "ALTER TABLE tb_user ADD INDEX idx_shop (shop_id)", "SELECT 1") FROM information_schema.STATISTICS WHERE TABLE_SCHEMA='campus_db' AND TABLE_NAME='tb_user' AND INDEX_NAME='idx_shop');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

-- 2. 菜品表（租户表，shop_id 必带）
CREATE TABLE IF NOT EXISTS tb_dish (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  shop_id BIGINT UNSIGNED NOT NULL COMMENT '租户/档口ID',
  name VARCHAR(128) NOT NULL,
  price BIGINT NOT NULL COMMENT '价格(分)',
  category_id INT NOT NULL,
  spicy_level TINYINT NOT NULL DEFAULT 0 COMMENT '0不辣 1微辣 2中辣 3特辣',
  is_halal TINYINT NOT NULL DEFAULT 0,
  allergens VARCHAR(255) DEFAULT NULL,
  ingredients VARCHAR(512) DEFAULT NULL,
  meal_period VARCHAR(64) DEFAULT NULL,
  description VARCHAR(512) DEFAULT NULL,
  status TINYINT NOT NULL DEFAULT 1 COMMENT '1在售 0下架',
  stock INT NOT NULL DEFAULT 999,
  create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  INDEX idx_shop (shop_id),
  INDEX idx_shop_status (shop_id, status),
  INDEX idx_price (price),
  INDEX idx_category (category_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='菜品知识库(租户隔离)';

-- 3. 管理员与商家账号（幂等）
INSERT IGNORE INTO tb_user (phone,nick_name,icon,role,shop_id) VALUES ('13900000000','平台管理员','',2,NULL);
INSERT IGNORE INTO tb_user (phone,nick_name,icon,role,shop_id) VALUES ('13900000001','档口1商家','',1,1);
INSERT IGNORE INTO tb_user (phone,nick_name,icon,role,shop_id) VALUES ('13900000002','档口2商家','',1,2);
INSERT IGNORE INTO tb_user (phone,nick_name,icon,role,shop_id) VALUES ('13900000003','档口3商家','',1,3);
INSERT IGNORE INTO tb_user (phone,nick_name,icon,role,shop_id) VALUES ('13900000004','档口4商家','',1,4);
INSERT IGNORE INTO tb_user (phone,nick_name,icon,role,shop_id) VALUES ('13900000005','档口5商家','',1,5);
INSERT IGNORE INTO tb_user (phone,nick_name,icon,role,shop_id) VALUES ('13900000006','档口6商家','',1,6);
INSERT IGNORE INTO tb_user (phone,nick_name,icon,role,shop_id) VALUES ('13900000007','档口7商家','',1,7);
INSERT IGNORE INTO tb_user (phone,nick_name,icon,role,shop_id) VALUES ('13900000008','档口8商家','',1,8);
INSERT IGNORE INTO tb_user (phone,nick_name,icon,role,shop_id) VALUES ('13900000009','档口9商家','',1,9);
INSERT IGNORE INTO tb_user (phone,nick_name,icon,role,shop_id) VALUES ('13900000010','档口10商家','',1,10);
INSERT IGNORE INTO tb_user (phone,nick_name,icon,role,shop_id) VALUES ('13900000011','档口11商家','',1,11);
INSERT IGNORE INTO tb_user (phone,nick_name,icon,role,shop_id) VALUES ('13900000012','档口12商家','',1,12);
INSERT IGNORE INTO tb_user (phone,nick_name,icon,role,shop_id) VALUES ('13900000013','档口13商家','',1,13);
INSERT IGNORE INTO tb_user (phone,nick_name,icon,role,shop_id) VALUES ('13900000014','档口14商家','',1,14);
INSERT IGNORE INTO tb_user (phone,nick_name,icon,role,shop_id) VALUES ('13900000015','档口15商家','',1,15);
INSERT IGNORE INTO tb_user (phone,nick_name,icon,role,shop_id) VALUES ('13900000016','档口16商家','',1,16);

-- 4. 菜品种子数据（幂等：按 shop_id+name 去重）
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 1,'鱼香肉丝盖饭',1200,1,2,0,NULL,'猪肉,木耳,胡萝卜,青椒','lunch,dinner','酸甜微辣，川味下饭经典，米饭可免费续',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=1 AND name='鱼香肉丝盖饭');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 1,'麻婆豆腐',900,1,3,0,'大豆','嫩豆腐,牛肉末,花椒,郫县豆瓣','lunch,dinner','麻辣鲜香，花椒味突出，配米饭最佳',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=1 AND name='麻婆豆腐');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 1,'宫保鸡丁',1400,1,2,0,'花生','鸡腿肉,花生米,干辣椒','lunch,dinner','糊辣荔枝口，含花生，微辣带甜',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=1 AND name='宫保鸡丁');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 2,'兰州牛肉面',1500,2,0,0,'小麦','牛骨汤,拉面,牛肉片,香菜,蒜苗','breakfast,lunch,dinner','一清二白三红四绿，汤头清爽不辣，可备注免香菜',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=2 AND name='兰州牛肉面');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 2,'牛肉拌面',1600,2,1,0,'小麦','拉面,牛肉片,辣子,黄瓜丝','lunch,dinner','干拌做法，微辣，夏天更开胃',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=2 AND name='牛肉拌面');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 2,'卤蛋',200,5,0,0,'蛋','鸡蛋,卤汁','breakfast,lunch,dinner','五香卤蛋，加面标配',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=2 AND name='卤蛋');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 3,'黄焖鸡米饭',1600,1,1,0,NULL,'鸡腿肉,香菇,青椒,土豆','lunch,dinner','酱香浓郁微辣，砂锅现焖，汤汁拌饭',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=3 AND name='黄焖鸡米饭');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 3,'黄焖排骨',1900,1,1,0,'大豆','猪肋排,土豆,香菇','lunch,dinner','酱香带骨，比鸡更饱腹',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=3 AND name='黄焖排骨');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 3,'酸辣土豆丝',700,1,2,0,NULL,'土豆,干辣椒,醋','lunch,dinner','酸辣爽脆，素菜便宜量大',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=3 AND name='酸辣土豆丝');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 4,'鸡胸超级碗',1800,3,0,0,NULL,'鸡胸肉,藜麦,生菜,圣女果,油醋汁','lunch,dinner','高蛋白低脂，约450大卡，健身减脂首选',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=4 AND name='鸡胸超级碗');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 4,'牛油果沙拉',1600,3,0,0,NULL,'牛油果,混合生菜,玉米粒,酸奶酱','lunch,dinner','素食友好，富含不饱和脂肪酸',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=4 AND name='牛油果沙拉');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 4,'低卡蔬菜卷',1200,3,0,0,'小麦','全麦饼皮,生菜,胡萝卜,鸡胸','breakfast,lunch','轻食便携，早八路上也能吃',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=4 AND name='低卡蔬菜卷');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 5,'冰鲜柠檬水',400,4,0,0,NULL,'柠檬,纯净水,冰糖','lunch,dinner,night','四块钱的快乐，冰爽解腻',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=5 AND name='冰鲜柠檬水');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 5,'珍珠奶茶',700,4,0,0,'乳制品','红茶,木薯珍珠,奶精','lunch,dinner,night','经典款，含乳制品，可去冰',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=5 AND name='珍珠奶茶');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 5,'摩天脆脆',900,4,0,0,'乳制品,小麦','冰淇淋,华夫脆筒,巧克力酱','lunch,dinner,night','甜品向，含乳制品与麸质',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=5 AND name='摩天脆脆');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 6,'香辣拌饭',1300,1,2,0,NULL,'米饭,五花肉,辣酱,溏心蛋,蔬菜','lunch,dinner','韩式辣酱拌饭，中辣，溏心蛋是灵魂',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=6 AND name='香辣拌饭');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 6,'芝士烤肉饭',1700,1,1,0,'乳制品','米饭,烤肉,芝士,玉米','lunch,dinner','芝士拉丝，微辣偏甜口',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=6 AND name='芝士烤肉饭');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 6,'部队锅',2200,1,2,0,'大豆,小麦','午餐肉,年糕,泡菜,拉面,芝士','dinner,night','两人份更划算，含泡菜发酵酸辣',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=6 AND name='部队锅');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 7,'武汉热干面',1000,2,1,0,'芝麻,小麦','碱水面,芝麻酱,萝卜丁,葱花','breakfast,lunch','芝麻酱浓香，微辣，早餐窗口常排队',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=7 AND name='武汉热干面');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 7,'蛋酒',400,4,0,0,'蛋','米酒,鸡蛋,桂花','breakfast','热干面标配，温热甜口，含酒精微量',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=7 AND name='蛋酒');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 7,'三鲜豆皮',1200,5,0,0,'大豆,小麦','糯米,豆皮,鲜肉,鲜菇','breakfast,lunch','武汉过早经典，糯米扎实顶饱',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=7 AND name='三鲜豆皮');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 8,'照烧鸡排便当',1800,1,0,0,'小麦','鸡排,照烧汁,米饭,西兰花','lunch,dinner','日式甜咸口，不辣，配菜每日换',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=8 AND name='照烧鸡排便当');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 8,'三文鱼刺身饭',2600,3,0,0,'鱼类','三文鱼,寿司饭,芥末,酱油','lunch,dinner','生冷向，含鱼类，芥末可单放',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=8 AND name='三文鱼刺身饭');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 8,'味噌汤',300,4,0,0,'大豆','味噌,豆腐,海带,葱','lunch,dinner','含大豆，暖胃，便当加购价',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=8 AND name='味噌汤');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 9,'新疆炒米粉',1500,2,3,0,NULL,'米粉,鸡肉,芹菜,新疆辣皮子','lunch,dinner','特辣可选微辣，酱香浓，分量大',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=9 AND name='新疆炒米粉');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 9,'大盘鸡拌面',2200,1,2,0,'小麦','鸡块,土豆,宽面,青椒','dinner,night','适合两人，中辣，宽面吸汁',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=9 AND name='大盘鸡拌面');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 9,'烤包子',600,5,0,0,'小麦','面皮,羊肉,洋葱','breakfast,lunch','现烤酥皮，清真可食，羊肉不膻',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=9 AND name='烤包子');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 10,'清真牛肉面',1500,2,0,1,'小麦','牛骨清汤,拉面,牛肉,香菜','breakfast,lunch,dinner','清真认证，汤清味正，不辣',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=10 AND name='清真牛肉面');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 10,'手抓羊肉饭',2000,1,1,1,NULL,'羊肉,胡萝卜,洋葱,米饭','lunch,dinner','清真，微辣，羊肉软嫩',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=10 AND name='手抓羊肉饭');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 10,'盖碗茶',300,4,0,1,NULL,'茶叶,枸杞,红枣,冰糖','lunch,dinner','清真，甜香解腻',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=10 AND name='盖碗茶');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 11,'香辣鸡腿堡',1300,5,2,0,'小麦,蛋','鸡腿肉,面包,生菜,沙拉酱','lunch,dinner,night','现炸鸡腿，中辣，含麸质与蛋',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=11 AND name='香辣鸡腿堡');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 11,'薯条',600,5,0,0,NULL,'马铃薯,植物油','lunch,dinner,night','现炸咸香，素',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=11 AND name='薯条');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 11,'奥尔良烤翅',1200,5,1,0,NULL,'鸡翅,奥尔良腌料','lunch,dinner,night','微辣带甜，两份更划算',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=11 AND name='奥尔良烤翅');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 12,'芋泥啵啵杯',1100,4,0,0,'乳制品','芋泥,鲜奶,木薯啵啵','lunch,dinner','绵密芋香，含乳制品，可少糖',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=12 AND name='芋泥啵啵杯');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 12,'杨枝甘露',1300,4,0,0,'芒果,乳制品','芒果,西柚,椰浆,西米','lunch,dinner','含芒果与乳制品，冰爽果香',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=12 AND name='杨枝甘露');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 12,'双皮奶',800,4,0,0,'乳制品,蛋','鲜奶,蛋清,红豆','lunch,dinner','含乳制品与蛋，温热或冰镇',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=12 AND name='双皮奶');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 13,'麻辣香锅',2400,1,3,0,NULL,'自选荤素,干辣椒,花椒,豆瓣','lunch,dinner,night','按份计价，特辣，可备注少油少辣',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=13 AND name='麻辣香锅');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 13,'酱香锅',2200,1,0,0,'大豆','自选荤素,甜面酱','lunch,dinner','不辣版，含大豆酱',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=13 AND name='酱香锅');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 13,'酸辣粉',1000,2,2,0,NULL,'红薯粉,酸醋,花生,香菜','lunch,dinner','酸辣开胃，含花生，可免香菜',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=13 AND name='酸辣粉');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 14,'炭火烤肉饭',1800,1,1,0,NULL,'猪五花,米饭,生菜,蒜片','lunch,dinner','炭火香，微辣，肉量足',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=14 AND name='炭火烤肉饭');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 14,'黑椒牛柳饭',1900,1,1,0,NULL,'牛柳,黑椒汁,洋葱,米饭','lunch,dinner','黑椒辛香，微辣，不甜',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=14 AND name='黑椒牛柳饭');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 14,'泡菜汤',900,4,2,0,'大豆','泡菜,豆腐,猪肉,年糕','lunch,dinner','含大豆，酸辣暖胃',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=14 AND name='泡菜汤');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 15,'凯撒鸡胸沙拉',1700,3,0,0,'蛋,乳制品,小麦','罗马生菜,鸡胸,帕玛森,面包丁','lunch,dinner','含蛋奶麸质，凯撒酱可单放',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=15 AND name='凯撒鸡胸沙拉');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 15,'三文鱼牛油果碗',2800,3,0,0,'鱼类','三文鱼,牛油果,糙米,海苔','lunch,dinner','含鱼类，优质脂肪，高蛋白',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=15 AND name='三文鱼牛油果碗');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 15,'鲜榨橙汁',700,4,0,0,NULL,'鲜橙','breakfast,lunch','无添加，维C，纯素',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=15 AND name='鲜榨橙汁');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 16,'砂锅牛肉粉',1600,2,1,0,'小麦','红薯粉,牛肉,骨汤,青菜','lunch,dinner','汤热粉滑，微辣，冬天最暖',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=16 AND name='砂锅牛肉粉');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 16,'酸汤肥牛粉',1800,2,2,0,NULL,'肥牛,金汤,粉丝,金针菇','lunch,dinner','酸辣开胃，中辣，汤都能喝',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=16 AND name='酸汤肥牛粉');
INSERT INTO tb_dish (shop_id,name,price,category_id,spicy_level,is_halal,allergens,ingredients,meal_period,description,status,stock) SELECT 16,'砂锅豆腐煲',1100,1,0,0,'大豆','嫩豆腐,香菇,白菜,粉丝','lunch,dinner','含大豆，不辣，素菜也能吃饱',1,999 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM tb_dish WHERE shop_id=16 AND name='砂锅豆腐煲');
