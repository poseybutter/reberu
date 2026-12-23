package reberu.progression.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import reberu.core.access.TeamContext;
import reberu.core.calendar.Workdays;

public class ProgressView {

    static final int RECENT_LIMIT = 20;

    private final JdbcClient jdbc;
    private final Workdays workdays;

    ProgressView(JdbcClient jdbc, Workdays workdays) {
        this.jdbc = jdbc;
        this.workdays = workdays;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Progress progress(TeamContext team) {
        String season = YearMonth.from(workdays.today(team.orgId())).toString();
        Optional<Stored> stored = jdbc.sql("""
                        SELECT total_exp, level, season, season_exp FROM member_progress
                        WHERE team_id = :team AND account_id = :account
                        """)
                .param("team", team.teamId().toString()).param("account", team.accountId().toString())
                .query((rs, rowNum) -> new Stored(rs.getInt("total_exp"), rs.getInt("level"),
                        rs.getString("season"), rs.getInt("season_exp")))
                .optional();
        int totalExp = stored.map(Stored::totalExp).orElse(0);
        int level = stored.map(Stored::level).orElse(1);
        int seasonExp = stored.filter(row -> season.equals(row.season())).map(Stored::seasonExp).orElse(0);
        long levelExp = Levels.requiredExp(level);
        long nextLevelExp = Levels.requiredExp(level + 1);
        int progressPercent = totalExp < levelExp
                ? 0
                : (int) ((totalExp - levelExp) * 100 / (nextLevelExp - levelExp));
        List<Entry> recent = jdbc.sql("""
                        SELECT source, amount, occurred_on, occurred_at FROM exp_ledger
                        WHERE team_id = :team AND account_id = :account
                        ORDER BY occurred_at DESC, id DESC
                        """ + "LIMIT " + RECENT_LIMIT)
                .param("team", team.teamId().toString()).param("account", team.accountId().toString())
                .query((rs, rowNum) -> new Entry(rs.getString("source"), rs.getInt("amount"),
                        rs.getDate("occurred_on").toLocalDate(),
                        rs.getObject("occurred_at", LocalDateTime.class).toInstant(ZoneOffset.UTC)))
                .list();
        return new Progress(level, totalExp, levelExp, nextLevelExp, progressPercent, season, seasonExp, recent);
    }

    public record Progress(int level, int totalExp, long levelExp, long nextLevelExp, int progressPercent,
            String season, int seasonExp, List<Entry> recent) {
    }

    public record Entry(String source, int amount, LocalDate occurredOn, Instant occurredAt) {
    }

    private record Stored(int totalExp, int level, String season, int seasonExp) {
    }

}
