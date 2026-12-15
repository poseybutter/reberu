package reberu.todo.repository;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import reberu.todo.entity.Todo;

public interface TodoRepository extends Repository<Todo, UUID> {

    Todo saveAndFlush(Todo todo);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select t from Todo t
            where t.teamId = :teamId and t.accountId = :accountId and t.id = :todoId and t.deletedAt is null
            """)
    Optional<Todo> findForUpdate(UUID teamId, UUID accountId, UUID todoId);

    @Query("""
            select t from Todo t
            where t.teamId = :teamId and t.accountId = :accountId and t.day = :day and t.deletedAt is null
            order by t.sortOrder, t.id
            """)
    List<Todo> findDay(UUID teamId, UUID accountId, LocalDate day);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select t from Todo t
            where t.teamId = :teamId and t.accountId = :accountId and t.day = :day and t.deletedAt is null
            order by t.sortOrder, t.id
            """)
    List<Todo> findDayForUpdate(UUID teamId, UUID accountId, LocalDate day);

    @Query("""
            select count(t) from Todo t
            where t.teamId = :teamId and t.accountId = :accountId and t.day = :day and t.deletedAt is null
            """)
    long countDay(UUID teamId, UUID accountId, LocalDate day);

    @Query("""
            select coalesce(max(t.sortOrder), -1) from Todo t
            where t.teamId = :teamId and t.accountId = :accountId and t.day = :day and t.deletedAt is null
            """)
    int lastOrder(UUID teamId, UUID accountId, LocalDate day);

}
