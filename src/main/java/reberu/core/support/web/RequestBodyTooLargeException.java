package reberu.core.support.web;

import java.io.IOException;

class RequestBodyTooLargeException extends IOException {

    RequestBodyTooLargeException() {
        super("요청 본문 상한 초과");
    }

}
