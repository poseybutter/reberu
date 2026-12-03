package reberu.core.calendar;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface Workdays {

    LocalDate today(UUID orgId);

    boolean isWorkday(UUID orgId, LocalDate day);

    List<LocalDate> workdaysBetween(UUID orgId, LocalDate from, LocalDate to);

}
