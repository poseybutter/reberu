package reberu.core.calendar.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.UUID;
import reberu.core.calendar.service.HolidayService;

public final class HolidayRequests {

    private HolidayRequests() {
    }

    public record Create(
            @NotNull LocalDate day,
            @NotNull @Size(max = HolidayService.NAME_MAX) String name) {
    }

    public record Rename(
            @NotNull Integer version,
            @NotNull @Size(max = HolidayService.NAME_MAX) String name) {
    }

    public record Created(UUID holidayId) {
    }

}
