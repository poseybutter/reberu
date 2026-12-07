package reberu.core.support;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RichTextTest {

    @Test
    @DisplayName("T-XSS-SANITIZE: 허용 태그와 a[href]는 남기고 순서·내용 그대로")
    void keepsAllowedTags() {
        String html = "<h3>제목</h3><p><strong>굵게</strong> <em>기울임</em> <u>밑줄</u> <s>취소</s><br>줄</p>"
                + "<ul><li>하나</li></ul><ol><li>둘</li></ol><blockquote>인용</blockquote>"
                + "<pre><code>코드</code></pre><h4>작은 제목</h4>"
                + "<p><a href=\"https://example.com/a\">웹</a> <a href=\"mailto:team@example.com\">메일</a></p>";

        assertThat(RichText.sanitize(html)).isEqualTo(html);
    }

    @Test
    @DisplayName("T-XSS-SANITIZE: script·style·iframe·img·svg는 내용까지 지우고 이벤트·style 속성은 지움")
    void removesScriptsAndEventAttributes() {
        assertThat(RichText.sanitize("<p>앞</p><script>alert(1)</script><p>뒤</p>")).isEqualTo("<p>앞</p><p>뒤</p>");
        assertThat(RichText.sanitize("<p onclick=\"alert(1)\" style=\"color:red\" class=\"x\">글</p>"))
                .isEqualTo("<p>글</p>");
        assertThat(RichText.sanitize("<p>글<img src=x onerror=alert(1)></p>")).isEqualTo("<p>글</p>");
        assertThat(RichText.sanitize("<p>글</p><style>p{}</style><iframe src=\"https://example.com\"></iframe>"))
                .isEqualTo("<p>글</p>");
        assertThat(RichText.sanitize("<p>글</p><svg><script>alert(1)</script></svg>")).isEqualTo("<p>글</p>");
        assertThat(RichText.sanitize("<p>글</p><noscript><p onclick=alert(1)>숨김</p></noscript>"))
                .doesNotContain("onclick", "noscript");
    }

    @Test
    @DisplayName("T-XSS-SANITIZE: javascript·data·vbscript·상대 주소 링크는 href를 지우고, a의 다른 속성도 지움")
    void removesDangerousLinks() {
        assertThat(RichText.sanitize("<a href=\"javascript:alert(1)\">x</a>")).isEqualTo("<a>x</a>");
        assertThat(RichText.sanitize("<a href=\"JaVaScRiPt:alert(1)\">x</a>")).isEqualTo("<a>x</a>");
        assertThat(RichText.sanitize("<a href=\"jav&#x09;ascript:alert(1)\">x</a>")).isEqualTo("<a>x</a>");
        assertThat(RichText.sanitize("<a href=\"data:text/html,<script>alert(1)</script>\">x</a>"))
                .isEqualTo("<a>x</a>");
        assertThat(RichText.sanitize("<a href=\"vbscript:msgbox(1)\">x</a>")).isEqualTo("<a>x</a>");
        assertThat(RichText.sanitize("<a href=\"/admin\">x</a>")).isEqualTo("<a>x</a>");
        assertThat(RichText.sanitize("<a href=\"https://example.com\" target=\"_blank\" rel=\"opener\" "
                + "onmouseover=\"alert(1)\">x</a>")).isEqualTo("<a href=\"https://example.com\">x</a>");
    }

    @Test
    @DisplayName("T-XSS-SANITIZE: 보이는 글이 없으면 null, 글만 있으면 이스케이프해서 그대로")
    void blankBecomesNull() {
        assertThat(RichText.sanitize(null)).isNull();
        assertThat(RichText.sanitize("  ")).isNull();
        assertThat(RichText.sanitize("<p> </p><br><script>alert(1)</script>")).isNull();
        assertThat(RichText.sanitize("1 < 2 & 3")).isEqualTo("1 &lt; 2 &amp; 3");
    }

    @Test
    @DisplayName("T-XSS-SANITIZE: 비분리 공백만 있으면 pre 안이어도 null, 글이 함께 있으면 그대로")
    void nonBreakingSpacesOnlyBecomesNull() {
        assertThat(RichText.sanitize("<p>&nbsp;</p>")).isNull();
        assertThat(RichText.sanitize("<pre>&nbsp;</pre>")).isNull();
        assertThat(RichText.sanitize("<pre>&#x2007;&#x202F;&#x3000;</pre>")).isNull();
        assertThat(RichText.sanitize("<pre>x&nbsp;</pre>")).isEqualTo("<pre>x&nbsp;</pre>");
    }

}
