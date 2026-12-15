package reberu.todo.dto;

import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class TodoRequests {

    private TodoRequests() {
    }

    public record Create(LocalDate day, String content) {
    }

    public record Update(@NotNull Integer version, String content) {
    }

    public record SetDone(@NotNull Boolean done) {
    }

    public record Reorder(@NotNull LocalDate day, @NotNull List<UUID> todoIds) {
    }

    public record Created(UUID todoId) {
    }

}
