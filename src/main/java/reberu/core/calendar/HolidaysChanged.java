package reberu.core.calendar;

import java.time.LocalDate;
import java.util.UUID;
import reberu.core.event.OrgScoped;

public record HolidaysChanged(UUID orgId, LocalDate day) implements OrgScoped {
}
