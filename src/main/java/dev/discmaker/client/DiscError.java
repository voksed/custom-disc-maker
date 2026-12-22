package dev.discmaker.client;

import java.util.Locale;

/**
 * An error with a code the user can look up (/discmaker error DM-201, README "Коды ошибок").
 * The detail is the technical reason (yt-dlp/ffmpeg/HTTP output), the code says what it means and what to do.
 */
public final class DiscError extends Exception {

    public enum Code {
        // 1xx: tools on this PC
        DM_101("ffmpeg не найден и не скачался",
                "Мод скачивает ffmpeg сам при первом запуске. Проверьте интернет или положите ffmpeg(.exe) в папку config/discmaker"),
        DM_102("yt-dlp не найден и не скачался",
                "Мод скачивает yt-dlp с GitHub сам. Если GitHub недоступен, скачайте yt-dlp вручную и положите в config/discmaker"),
        DM_103("Программа не ответила вовремя",
                "yt-dlp или ffmpeg зависли. Повторите; если повторяется — /discmaker reload и попробуйте снова"),

        // 2xx: YouTube
        DM_201("YouTube недоступен с этого компьютера",
                "Нет соединения с YouTube (в России он замедлен и блокируется). Укажите прокси только для YouTube "
                        + "(proxy=socks5://127.0.0.1:1080 в settings.properties) — так игра не пойдёт через VPN, "
                        + "который многие серверы банят. Или скачайте песню сами и загрузите файл с ПК кнопкой 📁"),
        DM_202("YouTube отказал в скачивании (HTTP 403)",
                "Обычно проходит само: подождите минуту и повторите. Помогает обновление yt-dlp (мод делает его сам раз в сутки) "
                        + "и установка Node.js"),
        DM_203("YouTube просит подтвердить, что вы не бот",
                "Укажите в settings.properties cookies_browser=firefox (или chrome/edge) — браузер, в котором вы вошли в YouTube. "
                        + "Либо загрузите файл с ПК"),
        DM_204("Видео 18+ и замены не нашлось",
                "Для 18+ нужен вход в аккаунт: cookies_browser=<ваш браузер> в settings.properties. Или найдите другую загрузку песни"),
        DM_205("Видео недоступно",
                "Видео удалено, приватное, только для спонсоров или заблокировано в вашей стране. Найдите другую загрузку"),
        DM_206("По запросу ничего не найдено",
                "Измените название или вставьте ссылку на видео"),
        DM_207("Трансляция ещё не началась",
                "Премьеры и эфиры можно записать только после их окончания"),
        DM_208("Ссылка не поддерживается",
                "Вставьте ссылку на видео YouTube (или другого сайта, который знает yt-dlp), название песни или путь к файлу"),
        DM_209("Яндекс Музыка не ответила",
                "Проверьте интернет и повторите. Или вставьте ссылку на YouTube либо файл с ПК"),
        DM_299("Ошибка yt-dlp",
                "Повторите позже. Если ошибка не уходит — /discmaker reload (yt-dlp обновится) или загрузите файл с ПК"),

        // 3xx: conversion
        DM_301("ffmpeg не смог перекодировать звук",
                "Файл повреждён или в нём нет звука. Попробуйте другой файл или другую ссылку"),
        DM_302("Трек слишком длинный для лимита размера",
                "Даже на минимальном качестве MP3 не влезает в max_size_mb. Обрежьте трек или увеличьте лимит, если сервер позволяет"),

        // 4xx: file host
        DM_401("Файлообменник переполнен (HTTP 507)",
                "Filebin временно забит. Повторите через пару минут или выберите другой хост кнопкой «Хост»"),
        DM_402("Файлообменник недоступен",
                "Нет соединения с хостом. Проверьте интернет или выберите другой хост кнопкой «Хост»"),
        DM_403("Файлообменник отклонил файл",
                "Хост ответил ошибкой. Выберите другой хост кнопкой «Хост»"),
        DM_404("Свой хост настроен неверно",
                "Проверьте custom_upload_url и остальные custom_* в settings.properties (пример в README)"),

        // 5xx: Minecraft server
        DM_501("Вы не на сервере",
                "Зайдите на сервер с плагином CustomDiscs и отправьте команды кнопками в меню"),
        DM_502("Сервер не ответил на /cd download",
                "Сервер не прислал подтверждение за 3 минуты. Нажмите «1. Загрузить» ещё раз"),
        DM_503("Сервер не смог скачать файл",
                "Плагин не принял ссылку: хост может быть запрещён на сервере или файл больше лимита. Выберите другой хост"),
        DM_504("Файла больше нет на сервере",
                "Сервер удалил старый файл; мод сделает его заново сам"),
        DM_505("Сервер не записал предмет",
                "Возьмите в руку пластинку или козий рог и нажмите «2. Записать». Проверьте, что у вас есть права на /customdisc"),
        DM_506("Не дождался пластинки в руке",
                "Возьмите пластинку или козий рог и нажмите «2. Записать» в меню"),
        DM_507("На сервере нет плагина CustomDiscs",
                "Команды /cd и /customdisc неизвестны серверу — мод работает только на серверах с CustomDiscs"),
        DM_508("Нет прав на команду",
                "Сервер запретил /cd download или /customdisc create для вас. Уточните у администрации"),

        // 6xx: file from this PC
        DM_601("Файл не найден",
                "Проверьте путь или выберите файл кнопкой 📁 / перетащите его в окно игры"),
        DM_602("Не удалось открыть окно выбора файла",
                "Перетащите файл в окно игры или вставьте путь к нему в поле ссылки"),

        // 9xx
        DM_901("Непредвиденная ошибка мода",
                "Повторите. Если не помогло — создайте issue на GitHub и приложите logs/latest.log");

        public final String title;
        public final String hint;

        Code(String title, String hint) {
            this.title = title;
            this.hint = hint;
        }

        /** "DM-201" */
        public String id() {
            return name().replace('_', '-');
        }

        /** Accepts "DM-201", "dm_201", "201". */
        public static Code parse(String s) {
            String n = s.trim().toUpperCase(Locale.ROOT).replace('-', '_');
            if (!n.startsWith("DM_")) n = "DM_" + n;
            try {
                return valueOf(n);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
    }

    public final Code code;
    public final String detail;

    public DiscError(Code code, String detail) {
        super(code.id() + ": " + code.title + (detail == null || detail.isBlank() ? "" : " (" + detail + ")"));
        this.code = code;
        this.detail = detail == null ? "" : detail;
    }

    public DiscError(Code code, String detail, Throwable cause) {
        this(code, detail);
        initCause(cause);
    }

    /** Sorts yt-dlp's last error line into a code. */
    public static Code classifyYoutube(String output) {
        String o = output.toLowerCase(Locale.ROOT);
        if (o.contains("not a bot")) return Code.DM_203;
        if (o.contains("confirm your age") || o.contains("age-restricted") || o.contains("inappropriate for some users")) {
            return Code.DM_204;
        }
        if (o.contains("premieres in") || o.contains("live event will begin") || o.contains("is upcoming")) return Code.DM_207;
        if (o.contains("unsupported url") || o.contains("is not a valid url")) return Code.DM_208;
        if (o.contains("private video") || o.contains("has been removed") || o.contains("video unavailable")
                || o.contains("members-only") || o.contains("not available in your country") || o.contains("copyright")
                || o.contains("does not exist") || o.contains("account associated with this video has been terminated")) {
            return Code.DM_205;
        }
        if (o.contains("http error 403") || o.contains("403: forbidden") || o.contains("403 forbidden")) return Code.DM_202;
        if (looksLikeNoConnection(o)) return Code.DM_201;
        return Code.DM_299;
    }

    /** Timeouts, resets and DNS failures: what a blocked or throttled YouTube looks like. */
    static boolean looksLikeNoConnection(String lowerOutput) {
        String o = lowerOutput;
        return o.contains("timed out") || o.contains("timeout") || o.contains("connection reset")
                || o.contains("connection refused") || o.contains("connection aborted") || o.contains("remote end closed")
                || o.contains("getaddrinfo failed") || o.contains("name or service not known")
                || o.contains("failed to resolve") || o.contains("unable to connect") || o.contains("network is unreachable")
                || o.contains("ssl: unexpected_eof") || o.contains("eof occurred in violation of protocol")
                || o.contains("winerror 10054") || o.contains("winerror 10060") || o.contains("errno 11001")
                || o.contains("read operation timed out") || o.contains("incompleteread");
    }
}
