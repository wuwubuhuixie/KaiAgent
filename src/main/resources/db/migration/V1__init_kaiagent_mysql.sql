-- 跨会话用户画像（单机默认 user_id = local）
CREATE TABLE IF NOT EXISTS kai_user_profile (
    user_id              VARCHAR(64)  NOT NULL PRIMARY KEY,
    display_name         VARCHAR(128) NULL,
    response_style       VARCHAR(32)  NOT NULL DEFAULT 'balanced',
    language_preference  VARCHAR(16)  NOT NULL DEFAULT 'auto',
    domain_hints_json    VARCHAR(2000) NOT NULL DEFAULT '[]',
    default_use_kb       TINYINT(1)   NOT NULL DEFAULT 1,
    notes                TEXT         NULL,
    created_at           DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at           DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 单次请求组装 system 提示后的 token 估算与裁剪统计（便于量化与排障）
CREATE TABLE IF NOT EXISTS kai_context_metric (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    session_id    VARCHAR(128) NULL,
    route         VARCHAR(32)  NOT NULL,
    token_before  INT          NOT NULL,
    token_after   INT          NOT NULL,
    dropped_pairs INT          NOT NULL DEFAULT 0,
    created_at    DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    INDEX idx_kai_ctx_session (session_id),
    INDEX idx_kai_ctx_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
