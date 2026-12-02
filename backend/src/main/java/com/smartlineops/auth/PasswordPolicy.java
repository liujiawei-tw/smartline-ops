package com.smartlineops.auth;

public final class PasswordPolicy {

    private PasswordPolicy() { }

    public static boolean accepts(String password) {
        // 以 Unicode 字元計數，中文、符號與表情符號不套用字母或數字組合限制，也不裁切空白。
        return password != null && password.codePointCount(0, password.length()) >= 1
                && password.codePointCount(0, password.length()) <= 4;
    }
}
