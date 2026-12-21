package reberu.progression.service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import reberu.core.access.ModuleSwitch;
import reberu.core.calendar.Workdays;
import reberu.core.module.ModuleStates;
import reberu.core.support.Uuids;
import reberu.progression.LevelUp;

public class ExpLedger {

    private final JdbcClient jdbc;
    private final ModuleStates moduleStates;
    private final ModuleSwitch moduleSwitch;
    private final Workdays workdays;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    ExpLedger(JdbcClient jdbc, ModuleStates moduleStates, ModuleSwitch moduleSwitch,
            Workdays workdays, ApplicationEventPublisher events, Clock clock) {
        this.jdbc = jdbc;
        this.moduleStates = moduleStates;
        this.moduleSwitch = moduleSwitch;
        this.workdays = workdays;
        this.events = events;
        this.clock = clock;
    }

    public record Grant(UUID orgId, UUID teamId, UUID accountId, String source, String key, int amount,
            Integer dailyCap, LocalDate occurredOn, Integer sourceVersion) {

        public Grant {
            if (amount <= 0) {
                throw new IllegalArgumentException("지급 양은 양수");
            }
        }

    }

    public record Revoke(UUID orgId, UUID teamId, String source, String key, Integer sourceVersion) {
    }

    @Transactional
    public void grant(Grant grant) {
        if (switchedOff(grant.teamId(), grant.source())) {
            return;
        }
        if (!advance(grant.teamId(), grant.key(), grant.sourceVersion())) {
            return;
        }
        if (grant.sourceVersion() == null) {
            if (grant.accountId() == null) {
                return;
            }
            lockProgress(grant.orgId(), grant.teamId(), List.of(grant.accountId()));
            if (keySum(grant.teamId(), grant.key()) != 0) {
                return;
            }
            LocalDate today = workdays.today(grant.orgId());
            give(grant, grant.occurredOn() == null ? today : grant.occurredOn(), today);
            return;
        }
        Optional<LastGrant> held = keySum(grant.teamId(), grant.key()) > 0
                ? lastGrant(grant.teamId(), grant.key())
                : Optional.empty();
        List<UUID> accounts = Stream.concat(held.map(LastGrant::accountId).stream(),
                        Stream.ofNullable(grant.accountId()))
                .distinct().sorted(Comparator.comparing(UUID::toString)).toList();
        if (accounts.isEmpty()) {
            return;
        }
        lockProgress(grant.orgId(), grant.teamId(), accounts);
        LocalDate today = workdays.today(grant.orgId());
        LocalDate occurredOn = grant.occurredOn() == null ? today : grant.occurredOn();
        if (held.isPresent()) {
            if (held.get().matches(grant.accountId(), grant.amount(), occurredOn)) {
                return;
            }
            takeBack(grant.orgId(), grant.teamId(), grant.source(), grant.key(), held.get(), today);
        }
        if (grant.accountId() != null) {
            give(grant, occurredOn, today);
        }
    }

    @Transactional
    public void revoke(Revoke revoke) {
        if (switchedOff(revoke.teamId(), revoke.source())) {
            return;
        }
        if (!advance(revoke.teamId(), revoke.key(), revoke.sourceVersion())) {
            return;
        }
        Optional<LastGrant> last = lastGrant(revoke.teamId(), revoke.key());
        if (last.isEmpty()) {
            return;
        }
        lockProgress(revoke.orgId(), revoke.teamId(), List.of(last.get().accountId()));
        if (keySum(revoke.teamId(), revoke.key()) <= 0) {
            return;
        }
        takeBack(revoke.orgId(), revoke.teamId(), revoke.source(), revoke.key(), last.get(),
                workdays.today(revoke.orgId()));
    }

    private void give(Grant grant, LocalDate occurredOn, LocalDate today) {
        if (grant.dailyCap() != null
                && netGrants(grant.teamId(), grant.accountId(), grant.source(), occurredOn) >= grant.dailyCap()) {
            return;
        }
        String season = YearMonth.from(occurredOn).toString();
        write(grant.teamId(), grant.accountId(), grant.source(), grant.key(), grant.amount(), season, occurredOn);
        apply(grant.orgId(), grant.teamId(), grant.accountId(), grant.amount(), season, today);
    }

    private void takeBack(UUID orgId, UUID teamId, String source, String key, LastGrant last, LocalDate today) {
        write(teamId, last.accountId(), source, key, -last.amount(), last.season(), last.occurredOn());
        apply(orgId, teamId, last.accountId(), -last.amount(), last.season(), today);
    }

    private boolean switchedOff(UUID teamId, String source) {
        return moduleStates.expSourceOwner(source)
                .map(module -> !moduleSwitch.enabledInTeam(teamId, module))
                .orElse(false);
    }

    private boolean advance(UUID teamId, String key, Integer sourceVersion) {
        if (sourceVersion == null) {
            return true;
        }
        ensure("SELECT COUNT(*) FROM exp_key_state WHERE team_id = :team AND idempotency_key = :key",
                """
                        INSERT INTO exp_key_state (id, team_id, idempotency_key, source_version, updated_at)
                        VALUES (:id, :team, :key, -1, :now)
                        """, Map.of("team", teamId.toString(), "key", key));
        int stored = jdbc.sql("""
                        SELECT source_version FROM exp_key_state
                        WHERE team_id = :team AND idempotency_key = :key FOR UPDATE
                        """)
                .param("team", teamId.toString()).param("key", key).query(Integer.class).single();
        if (sourceVersion <= stored) {
            return false;
        }
        jdbc.sql("""
                        UPDATE exp_key_state SET source_version = :version, updated_at = :now
                        WHERE team_id = :team AND idempotency_key = :key
                        """)
                .param("version", sourceVersion).param("now", now())
                .param("team", teamId.toString()).param("key", key).update();
        return true;
    }

    private void lockProgress(UUID orgId, UUID teamId, List<UUID> accounts) {
        String season = YearMonth.from(workdays.today(orgId)).toString();
        for (UUID accountId : accounts) {
            ensure("SELECT COUNT(*) FROM member_progress WHERE team_id = :team AND account_id = :account",
                    """
                            INSERT INTO member_progress (id, team_id, account_id, total_exp, level, season, season_exp,
                                version, updated_at)
                            VALUES (:id, :team, :account, 0, 1, :season, 0, 0, :now)
                            """, Map.of("team", teamId.toString(), "account", accountId.toString(), "season", season));
        }
        for (UUID accountId : accounts) {
            jdbc.sql("""
                            SELECT id FROM member_progress
                            WHERE team_id = :team AND account_id = :account FOR UPDATE
                            """)
                    .param("team", teamId.toString()).param("account", accountId.toString()).query(String.class)
                    .single();
        }
    }

    private void ensure(String countSql, String insertSql, Map<String, Object> row) {
        if (exists(countSql, row)) {
            return;
        }
        jdbc.sql("SELECT id FROM team WHERE id = :team FOR UPDATE").params(row).query(String.class).optional();
        if (exists(countSql, row)) {
            return;
        }
        jdbc.sql(insertSql).params(row).param("id", Uuids.v7().toString()).param("now", now()).update();
    }

    private boolean exists(String countSql, Map<String, Object> row) {
        return jdbc.sql(countSql).params(row).query(Long.class).single() > 0;
    }

    private int keySum(UUID teamId, String key) {
        return jdbc.sql("SELECT COALESCE(SUM(amount), 0) FROM exp_ledger WHERE team_id = :team"
                        + " AND idempotency_key = :key")
                .param("team", teamId.toString()).param("key", key).query(Integer.class).single();
    }

    private int netGrants(UUID teamId, UUID accountId, String source, LocalDate day) {
        return jdbc.sql("""
                        SELECT COALESCE(SUM(CASE WHEN amount > 0 THEN 1 ELSE -1 END), 0) FROM exp_ledger
                        WHERE team_id = :team AND account_id = :account AND source = :source AND occurred_on = :day
                        """)
                .param("team", teamId.toString()).param("account", accountId.toString())
                .param("source", source).param("day", day).query(Integer.class).single();
    }

    private Optional<LastGrant> lastGrant(UUID teamId, String key) {
        return jdbc.sql("""
                        SELECT account_id, amount, season, occurred_on FROM exp_ledger
                        WHERE team_id = :team AND idempotency_key = :key AND amount > 0
                        ORDER BY seq DESC LIMIT 1
                        """)
                .param("team", teamId.toString()).param("key", key)
                .query((rs, rowNum) -> new LastGrant(UUID.fromString(rs.getString("account_id")),
                        rs.getInt("amount"), rs.getString("season"), rs.getDate("occurred_on").toLocalDate()))
                .optional();
    }

    private void write(UUID teamId, UUID accountId, String source, String key, int amount, String season,
            LocalDate occurredOn) {
        int seq = jdbc.sql("SELECT COALESCE(MAX(seq), 0) + 1 FROM exp_ledger WHERE team_id = :team"
                        + " AND idempotency_key = :key")
                .param("team", teamId.toString()).param("key", key).query(Integer.class).single();
        jdbc.sql("""
                        INSERT INTO exp_ledger (id, team_id, account_id, source, idempotency_key, seq, amount, season,
                            occurred_on, occurred_at)
                        VALUES (:id, :team, :account, :source, :key, :seq, :amount, :season, :day, :now)
                        """)
                .param("id", Uuids.v7().toString()).param("team", teamId.toString())
                .param("account", accountId.toString()).param("source", source).param("key", key)
                .param("seq", seq).param("amount", amount).param("season", season).param("day", occurredOn)
                .param("now", now()).update();
    }

    private void apply(UUID orgId, UUID teamId, UUID accountId, int amount, String entrySeason, LocalDate today) {
        Progress progress = jdbc.sql("""
                        SELECT total_exp, level, season, season_exp FROM member_progress
                        WHERE team_id = :team AND account_id = :account
                        """)
                .param("team", teamId.toString()).param("account", accountId.toString())
                .query((rs, rowNum) -> new Progress(teamId, accountId, rs.getInt("total_exp"), rs.getInt("level"),
                        rs.getString("season"), rs.getInt("season_exp")))
                .single();
        String current = YearMonth.from(today).toString();
        int total = progress.totalExp() + amount;
        int seasonExp = current.equals(progress.season()) ? progress.seasonExp() : 0;
        if (current.equals(entrySeason)) {
            seasonExp += amount;
        }
        int level = Math.max(progress.level(), Levels.levelFor(total));
        LocalDateTime now = now();
        jdbc.sql("""
                        UPDATE member_progress SET total_exp = :total, level = :level, season = :season,
                            season_exp = :seasonExp, version = version + 1, updated_at = :now
                        WHERE team_id = :team AND account_id = :account
                        """)
                .param("total", total).param("level", level).param("season", current).param("seasonExp", seasonExp)
                .param("now", now).param("team", progress.teamId().toString())
                .param("account", progress.accountId().toString()).update();
        for (int unlocked = progress.level() + 1; unlocked <= level; unlocked++) {
            jdbc.sql("""
                            INSERT INTO level_reward_unlock (id, team_id, account_id, level, unlocked_at)
                            VALUES (:id, :team, :account, :level, :now)
                            """)
                    .param("id", Uuids.v7().toString()).param("team", progress.teamId().toString())
                    .param("account", progress.accountId().toString()).param("level", unlocked).param("now", now)
                    .update();
        }
        if (level > progress.level()) {
            events.publishEvent(new LevelUp(orgId, progress.teamId(), progress.accountId(), progress.level(), level));
        }
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant().truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC);
    }

    private record Progress(UUID teamId, UUID accountId, int totalExp, int level, String season, int seasonExp) {
    }

    private record LastGrant(UUID accountId, int amount, String season, LocalDate occurredOn) {

        boolean matches(UUID account, int grantAmount, LocalDate day) {
            return accountId.equals(account) && amount == grantAmount && occurredOn.equals(day);
        }

    }

}
