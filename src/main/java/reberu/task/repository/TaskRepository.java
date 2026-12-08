package reberu.task.repository;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import reberu.task.entity.Task;

public interface TaskRepository extends Repository<Task, UUID> {

    Task saveAndFlush(Task task);

    Optional<Task> findByTeamIdAndIdAndDeletedAtIsNull(UUID teamId, UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Task t where t.teamId = :teamId and t.id = :taskId and t.deletedAt is null")
    Optional<Task> findForUpdate(UUID teamId, UUID taskId);

}
