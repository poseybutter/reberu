package reberu.core.access;

import java.time.Instant;

public interface TeamVisits {

    void visited(TeamContext team, Instant at);

}
