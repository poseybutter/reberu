package reberu.attendance;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import reberu.core.event.TeamScoped;

public record AttendanceRecorded(UUID orgId, UUID teamId, UUID accountId, LocalDate workday, Instant checkedInAt,
        int streak, LocalDate streakStart) implements TeamScoped {
}
