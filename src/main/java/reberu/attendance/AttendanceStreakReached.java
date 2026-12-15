package reberu.attendance;

import java.time.LocalDate;
import java.util.UUID;
import reberu.core.event.TeamScoped;

public record AttendanceStreakReached(UUID orgId, UUID teamId, UUID accountId, LocalDate streakStart, int threshold,
        LocalDate workday) implements TeamScoped {
}
