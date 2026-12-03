package reberu.core.calendar.dto;

import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import java.util.UUID;

public final class HolidayRequests {

    private HolidayRequests() {
    }

    public record Create(
            @NotNull LocalDate day,
            @NotNull String name) {
    }

    public record Rename(
            @NotNull Integer version,
            @NotNull String name) {
    }

    public record Created(UUID holidayId) {
    }

}
