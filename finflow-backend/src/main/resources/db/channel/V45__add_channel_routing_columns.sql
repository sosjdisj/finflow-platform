-- ============================================================
-- 渠道动态路由：配置优先级与权重
-- priority 数值越小越优先，仅在同一支付方式的最低优先级层内做权重随机；
-- weight <= 0 视为不参与分流（同层权重全为 0 时退化为按查询顺序取第一个）。
-- 存量渠道统一取默认值，行为与改造前（按查询顺序取第一个）保持一致。
-- ============================================================
ALTER TABLE finflow_channel.payment_channel
    ADD COLUMN priority INT NOT NULL DEFAULT 100 COMMENT '路由优先级：数值越小越优先' AFTER enabled,
    ADD COLUMN weight   INT NOT NULL DEFAULT 100 COMMENT '同优先级内加权随机权重：<=0 不参与' AFTER priority;
