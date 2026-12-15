package reberu.attendance.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import reberu.core.access.TeamContext;
import reberu.core.access.TeamVisits;
import reberu.core.support.ReberuException;

public class AttendanceVisits implements TeamVisits {

    static final int MAX_ENTRIES = 100_000;
    static final long SKIP_SECONDS = 60;

    private final AttendanceService attendance;
    private final Map<Key, Instant> checkedUntil = new ConcurrentHashMap<>();

    AttendanceVisits(AttendanceService attendance) {
        this.attendance = attendance;
    }

    @Override
    public void visited(TeamContext team, Instant at) {
        if (team.role() == null) {
            return;
        }
        Key key = new Key(team.accountId(), team.teamId());
        Instant until = checkedUntil.get(key);
        if (until != null && at.isBefore(until)) {
            return;
        }
        Instant next;
        try {
            attendance.record(team, at);
            ZoneId zone = attendance.zone(team.orgId());
            next = LocalDate.ofInstant(at, zone).plusDays(1).atStartOfDay(zone).toInstant();
        }
        catch (ReberuException skipped) {
            next = at.plusSeconds(SKIP_SECONDS);
        }
        trim(at);
        checkedUntil.put(key, next);
    }

    private void trim(Instant at) {
        if (checkedUntil.size() < MAX_ENTRIES) {
            return;
        }
        checkedUntil.values().removeIf(until -> !at.isBefore(until));
        if (checkedUntil.size() >= MAX_ENTRIES) {
            checkedUntil.clear();
        }
    }

    private record Key(UUID accountId, UUID teamId) {
    }

}
