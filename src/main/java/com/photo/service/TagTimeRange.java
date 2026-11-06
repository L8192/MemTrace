package com.photo.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.photo.entity.Photo;
import com.photo.mapper.PhotoMapper;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 打标的时间范围：只处理某段时间之后「导入」的照片，避免重复识别已打过标的旧照片。
 * 取值：last_hour / today / last_24h / last_7d / all。
 */
public final class TagTimeRange {

    public static final String ALL = "all";

    private TagTimeRange() {
    }

    /** 兼容模型/前端传的中文与简写，无法识别时按 all */
    public static String normalize(String range) {
        if (range == null || range.isBlank()) {
            return ALL;
        }
        String r = range.trim().toLowerCase(Locale.ROOT);
        if (r.contains("24")) {
            return "last_24h";
        }
        if (r.contains("7") || r.contains("week") || r.contains("周")) {
            return "last_7d";
        }
        if (r.contains("hour") || r.contains("小时") || r.contains("刚")
                || r.contains("recent") || r.contains("new")) {
            return "last_hour";
        }
        if (r.contains("today") || r.contains("今天")) {
            return "today";
        }
        return ALL;
    }

    /** 返回 null 表示不限时间 */
    public static LocalDateTime cutoff(String range) {
        return switch (normalize(range)) {
            case "last_hour" -> LocalDateTime.now().minusHours(1);
            case "today" -> LocalDate.now().atStartOfDay();
            case "last_24h" -> LocalDateTime.now().minusHours(24);
            case "last_7d" -> LocalDateTime.now().minusDays(7);
            default -> null;
        };
    }

    public static String describe(String range) {
        return switch (normalize(range)) {
            case "last_hour" -> "最近 1 小时";
            case "today" -> "今天";
            case "last_24h" -> "最近 24 小时";
            case "last_7d" -> "最近 7 天";
            default -> "全部";
        };
    }

    /** cutoff 为 null 时返回 null，表示不按时间过滤 */
    public static Set<Long> importedIds(PhotoMapper photoMapper, LocalDateTime cutoff) {
        if (cutoff == null) {
            return null;
        }
        return photoMapper.selectList(new LambdaQueryWrapper<Photo>()
                        .select(Photo::getId)
                        .ge(Photo::getImportTime, cutoff))
                .stream()
                .map(Photo::getId)
                .collect(Collectors.toSet());
    }
}
