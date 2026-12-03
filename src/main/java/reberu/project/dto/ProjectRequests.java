package reberu.project.dto;

import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import reberu.project.service.ProjectService.FieldInput;
import reberu.project.service.ProjectService.ProjectInput;

public final class ProjectRequests {

    private ProjectRequests() {
    }

    public record Create(
            String name,
            String description,
            UUID leadId,
            List<UUID> memberIds,
            LocalDate startDate,
            LocalDate endDate,
            List<FieldValue> fields) {

        public ProjectInput toInput() {
            return input(name, description, leadId, memberIds, startDate, endDate, fields);
        }

    }

    public record Update(
            @NotNull Integer version,
            String name,
            String description,
            UUID leadId,
            List<UUID> memberIds,
            LocalDate startDate,
            LocalDate endDate,
            List<FieldValue> fields) {

        public ProjectInput toInput() {
            return input(name, description, leadId, memberIds, startDate, endDate, fields);
        }

    }

    public record FieldValue(UUID fieldId, String value) {
    }

    public record Created(UUID projectId) {
    }

    private static ProjectInput input(String name, String description, UUID leadId, List<UUID> memberIds,
            LocalDate startDate, LocalDate endDate, List<FieldValue> fields) {
        return new ProjectInput(name, description, leadId, memberIds, startDate, endDate, fields == null ? null
                : fields.stream().map(field -> field == null ? null : new FieldInput(field.fieldId(), field.value()))
                        .toList());
    }

}
