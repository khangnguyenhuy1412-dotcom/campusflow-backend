CREATE TABLE reward_catalog (
 code VARCHAR(32) PRIMARY KEY,
 name VARCHAR(100) NOT NULL,
 kind VARCHAR(20) NOT NULL,
 cost INT NOT NULL DEFAULT 0,
 days_valid INT NOT NULL,
 enabled BOOLEAN NOT NULL DEFAULT TRUE,
 CHECK(cost >= 0 AND days_valid BETWEEN 1 AND 365)
);
INSERT INTO reward_catalog(code,name,kind,cost,days_valid) VALUES
 ('GOLD','Vương miện vàng','FRAME',0,7),
 ('SILVER','Ánh bạc','FRAME',0,7),
 ('BRONZE','Đồng cổ','FRAME',0,7),
 ('RISING','Thành viên nổi bật','FRAME',0,7),
 ('GREEN','Đại sứ xanh','FRAME',0,7),
 ('DIAMOND','Kim cương','FRAME',0,7),
 ('STREAK','Ba tuần tỏa sáng','FRAME',0,30),
 ('FOREST','Rừng thông','THEME',0,7),
 ('LEAF','Người trao xanh','BADGE',0,30),
 ('STAR','Phong độ ấn tượng','BADGE',0,30),
 ('DAWN','Bình minh','THEME',80,14),
 ('OCEAN','Biển xanh','FRAME',50,14),
 ('BUMP','Phiếu đẩy tin','PROMO',60,14),
 ('FEATURE','Phiếu nổi bật','PROMO',100,14),
 ('PASS','Voucher chủ đề Rừng thông','PASS',120,30);

CREATE TABLE reward_periods (
 week_start DATE PRIMARY KEY,
 approved_by BIGINT NULL,
 approved_at TIMESTAMP NULL,
 preview_hash CHAR(64) NULL,
 policy_version INT NOT NULL DEFAULT 1
);
CREATE TABLE reward_grants (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 user_id BIGINT NOT NULL,
 code VARCHAR(32) NOT NULL,
 week_start DATE NULL,
 origin VARCHAR(80) NOT NULL,
 source_key VARCHAR(120) NOT NULL UNIQUE,
 cost INT NOT NULL,
 duration_days INT NOT NULL,
 state VARCHAR(16) NOT NULL,
 equipped BOOLEAN NOT NULL DEFAULT FALSE,
 item_id BIGINT NULL,
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 expires_at TIMESTAMP NOT NULL,
 promoted_until TIMESTAMP NULL,
 FOREIGN KEY (code) REFERENCES reward_catalog(code),
 FOREIGN KEY (week_start) REFERENCES reward_periods(week_start),
 INDEX ix_reward_user(user_id,state,expires_at),
 INDEX ix_reward_promos(state,promoted_until)
);
CREATE TABLE reward_events (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 grant_id BIGINT NOT NULL,
 actor_id BIGINT NOT NULL,
 action VARCHAR(24) NOT NULL,
 reason VARCHAR(255) NULL,
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 FOREIGN KEY (grant_id) REFERENCES reward_grants(id),
 INDEX ix_reward_event(grant_id,id)
);
