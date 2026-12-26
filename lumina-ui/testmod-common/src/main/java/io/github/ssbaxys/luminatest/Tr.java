package io.github.ssbaxys.luminatest;

import io.github.ssbaxys.lumina.i18n.I18n;

/**
 * Тексты страниц витрины написаны по-русски прямо в коде; для остальных языков берётся английский
 * перевод из {@link ShowcaseEnglish}, а для китайского — перевод из {@link ShowcaseChinese}.
 * Перевод выбирается в момент сборки страницы.
 */
final class Tr {
    private Tr() {
    }

    static boolean russian() {
        String code = I18n.current();
        return code != null && code.startsWith("ru");
    }

    /** Русская строка как есть или её перевод на текущий язык (если его нет — исходная строка). */
    static String r(String russian) {
        if (russian()) {
            return russian;
        }
        String code = I18n.current();
        if (code != null && code.startsWith("zh")) {
            String chinese = ShowcaseChinese.TEXT.get(russian);
            if (chinese != null) {
                return chinese;
            }
        }
        String english = ShowcaseEnglish.TEXT.get(russian);
        return english != null ? english : russian;
    }
}
