package reberu.attendance.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reberu.core.access.TeamContext;
import reberu.core.access.TeamVisits;
import reberu.core.support.ReberuException;

public class AttendanceVisits implements TeamVisits {

    static final int MAX_ENTRIES = 100_000;
    static final long SKIP_SECONDS = 60;
    private static final Logger log = LoggerFactory.getLogger(AttendanceVisits.class);

    private final AttendanceService attendance;
    private final Map<Key, Window> checked = new ConcurrentHashMap<>();

    AttendanceVisits(AttendanceService attendance) {
        this.attendance = attendance;
    }

    @Override
    public void visited(TeamContext team, Instant at) {
        if (team.role() == null) {
            return;
        }
        Key key = new Key(team.accountId(), team.teamId());
        Window window = checked.get(key);
        if (window != null && window.contains(at)) {
            return;
        }
        Window next;
        try {
            attendance.record(team, at);
            ZoneId zone = attendance.zone(team.orgId());
            LocalDate day = LocalDate.ofInstant(at, zone);
            next = new Window(day.atStartOfDay(zone).toInstant(), day.plusDays(1).atStartOfDay(zone).toInstant());
        }
        catch (ReberuException skipped) {
            next = new Window(at, at.plusSeconds(SKIP_SECONDS));
        }
        catch (RuntimeException failure) {
            log.warn("출석 처리 실패: team={}", team.teamId(), failure);
            return;
        }
        trim(at);
        checked.put(key, next);
    }

    private void trim(Instant at) {
        if (checked.size() < MAX_ENTRIES) {
            return;
        }
        checked.values().removeIf(window -> !at.isBefore(window.until()));
        if (checked.size() >= MAX_ENTRIES) {
            checked.clear();
        }
    }

    private record Key(UUID accountId, UUID teamId) {
    }

    private record Window(Instant from, Instant until) {

        boolean contains(Instant at) {
            return !at.isBefore(from) && at.isBefore(until);
        }

    }

}
