package io.channel;

import org.springframework.http.HttpStatus;

final class Problem extends RuntimeException {
    final HttpStatus status;
    Problem(HttpStatus status, String reason) {
        super(reason);
        this.status = status;
    }

    static Problem bad(String s) { return new Problem(HttpStatus.BAD_REQUEST, s); }
    static Problem conflict(String s) { return new Problem(HttpStatus.CONFLICT, s); }
    static Problem missing() { return new Problem(HttpStatus.NOT_FOUND, "记录不存在或超出当前授权范围。"); }
    static Problem mismatch() { return conflict("销售证据核对失败，已停止生成建议和写入，请重新查询。"); }
}
