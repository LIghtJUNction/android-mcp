package io.github.lightjunction.androidmcp.core;

/** Fixed diagnostics only. Neither an action receipt nor an instruction to replay an action. */
final class NavigationFailure extends IllegalStateException {
    enum Code {
        SCREEN_REQUIRED("请先读取同一应用和屏幕的最新 screen，再执行一步操作"),
        STALE_REVISION("页面版本已失效或不匹配，请重新读取同一应用和屏幕的 screen"),
        CONTROL_BUSY("上一步尚未结束，请稍后重新读取页面"),
        UNSUPPORTED_PROFILE("当前插件不支持该应用配置，请核对插件支持范围"),
        FOREGROUND_BUSY("目标应用正在其他屏幕使用，请等待应用退到后台");

        final String detail;
        Code(String detail) { this.detail = detail; }
    }

    final Code code;
    NavigationFailure(Code code) {
        super(code.detail);
        this.code = code;
    }

    // API v1 plugins need no compile-time dependency on Core. Never reflect arbitrary
    // argument messages (including user text) or infer a reason from INVALID_ARGUMENT.
    static NavigationFailure fromAdapter(Throwable cause) {
        if (!(cause instanceof IllegalArgumentException) || cause.getMessage() == null) return null;
        return switch (cause.getMessage()) {
            case "AMCP:STALE_REVISION" -> new NavigationFailure(Code.STALE_REVISION);
            case "AMCP:UNSUPPORTED_PROFILE" -> new NavigationFailure(Code.UNSUPPORTED_PROFILE);
            case "AMCP:FOREGROUND_BUSY" -> new NavigationFailure(Code.FOREGROUND_BUSY);
            default -> null;
        };
    }
}
