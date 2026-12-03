package com.bringmycart.bmc.productintelligence.comparison;

import java.time.LocalDate;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Reserves application-level API.SH credits atomically before each outbound call. */
@Component
public class ApiShCreditBudget {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ApiShCreditBudget.class);
    private final JdbcTemplate jdbcTemplate;
    private final ApiShProperties properties;

    public ApiShCreditBudget(JdbcTemplate jdbcTemplate, ApiShProperties properties) {
        this.jdbcTemplate = jdbcTemplate;
        this.properties = properties;
    }

    public boolean reserve(int credits) {
        if (credits < 1 || properties.getMonthlyBudgetCredits() < 1) return false;
        LocalDate period = LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1);
        Integer reservedCredits = jdbcTemplate.query("""
            WITH period_lock AS MATERIALIZED (
                SELECT pg_advisory_xact_lock(hashtextextended('api-sh-credit:' || CAST(? AS TEXT), 0))
            ), reservation AS (
                INSERT INTO api_sh_credit_usage (accounting_period, reserved_credits, updated_at)
                SELECT ?, ?, CURRENT_TIMESTAMP FROM period_lock
                ON CONFLICT (accounting_period) DO UPDATE
                   SET reserved_credits = api_sh_credit_usage.reserved_credits + EXCLUDED.reserved_credits,
                       updated_at = CURRENT_TIMESTAMP
                 WHERE api_sh_credit_usage.reserved_credits + EXCLUDED.reserved_credits <= ?
                RETURNING reserved_credits
            )
            SELECT reserved_credits FROM reservation
            """, rs -> rs.next() ? rs.getInt(1) : null,
            period, period, credits, properties.getMonthlyBudgetCredits());
        boolean accepted = reservedCredits != null && reservedCredits <= properties.getMonthlyBudgetCredits();
        log.info("API.SH credit reservation credits={} accepted={} consumed={} budget={}", credits, accepted,
            reservedCredits, properties.getMonthlyBudgetCredits());
        return accepted;
    }
}
