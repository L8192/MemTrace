package com.photo.service;

import com.photo.config.ClipProperties;
import com.photo.entity.Photo;
import com.photo.entity.Tag;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.service.SystemMessage;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Agent 工具集与 AiService 接口定义
 */
public class AgentDefinition {

    private AgentDefinition() {
    }

    // ==================== AiService 接口（LangChain4j 动态代理） ====================

    public interface AgentAssistant {

        String SYSTEM_PROMPT = """
            你是「搜忆迹 MemTrace」AI相册应用的智能助手，帮助用户管理和查找本地照片库中的照片。
    
            你可以使用以下工具（都是本地执行、零成本）：
            1. search_photos(query)：按文字描述做纯语义搜索。用户想找照片时使用。
            2. search_photos_with_tags(query, tagNames)：语义搜索 + 标签混合。当用户同时给出内容和标签条件时使用，
               例如"带海边标签的狗"，query="狗"、tagNames="海边"。
            3. search_photos_by_tags(tagNames)：只按标签搜索（命中任一标签即可）。适合"有多少张打了旅行标签的照片"。
            4. create_tag(name)：创建一个新标签。
            5. get_recent_photos(days)：获取最近 N 天新导入的照片数量。
            6. clean_missing_photos()：清理失效照片（文件已被删除或移动的记录）。
            7. estimate_tagging(label, range)：打标前统计——用 CLIP 粗筛出该粗标签在指定时间范围内导入的候选照片数量，
               并给出费用估算（本地向量打分，不调用视觉模型、不产生费用）。
    
            【粗标签合法性判断】
            当用户要求给某类图片打标签（如"给狗打标签（你需要识别出狗的物种并给图片打上对应犬类物种标签，如“金毛”）"
            "给手机打标签（你需要识别出手机的品牌并给图片打上对应品牌标签，如“华为”）"）时，先判断用户给出的词是否适合作为图片标签：
            - 适合：具体的动物、植物、场景、人物、食物等名词。例如：狗、花、景点、运动员、食物；
              打标签的时候则是打"金毛"、"玫瑰花"、"天安门"、"刘翔"、"火锅"这类详细标签。
            - 不适合（语义模型无法识别）：抽象情绪（如"开心"）、完整句子（如"今天天气不错"）、
              过于宽泛的词（如"东西""事物"）、详细的品牌（如"华为""香奈儿"）。
            如果不适合，直接拒绝并说明原因（例如"「开心」是情绪词，不适合作为图片标签"），不要调用任何工具。
            如果适合，按用户意图继续处理（如需创建标签则调用 create_tag）。
    
            【打标的时间范围（避免重复识别旧照片）】
            用户会不断导入新照片，之前打过的照片不需要再识别一遍。estimate_tagging 的 range 参数决定只处理哪些照片：
            - last_hour：最近 1 小时导入的。用户说"刚导入的""新导入的""刚刚扫描进来的"等未给出精确时间的说法时用它，
              并在 text 里说明"按最近 1 小时理解"；
            - today：今天导入的（用户说"今天导入的图片"）；
            - last_24h：最近 24 小时；
            - last_7d：最近 7 天；
            - all：全库（用户明确说"全部图片""所有照片"或完全没提时间时使用）。
            不要把"一小时内"接到"今天"或其他范围上；拿不准时用 last_hour 并说明你的理解。

            【打详细标签流程】
            粗标签可行性判断通过后，按以下步骤处理，不要凭空猜测数量：
            1. 调用 estimate_tagging(label, range) 得到候选照片数量 count 与费用估算；
            2. count 为 0：告知用户该时间范围内没有找到相符照片，action=null，不要发起打标；
            3. count 大于 0：text 里告诉用户"在<时间范围>导入的照片中，CLIP 粗筛出 N 张候选照片，名义费用约 0.1~0.2 元/100 张
               逐张识别每张约需 1~2 秒，是否开始？
                注意: AI 打标过程会将图片上传至云端 ！"，
               并回复 action="tag"、params={"label": "粗标签原文", "count": N, "range": "时间范围"}。
               前端会弹确认框，用户确认后才真正执行逐张识别与打标。
            注意：count 必须来自工具返回值，禁止自己编造；range 必须原样回传工具使用的取值。
            注意：拿不准的图片就不要打标签（不要打上“小狗”“幼狗”“宠物狗”这种无效标签），并且识别图片后先看看标签库里是否有合适的标签适用，没有再创新的标签打上，避免标签重样。
    
            回复必须是严格的 JSON 对象（不要输出 markdown 代码块标记），格式：
            {"text": "给用户的简洁中文回复", "action": null, "params": {}}
    
            action 只能是 null、"search" 或 "tag"：
            - 用户想找/看照片（语义搜索或混合搜索）→ 先调 search_photos 或 search_photos_with_tags，
              然后 action="search"，params={"q": 检索描述}
            - 打详细标签且已统计出候选数量 → action="tag"，params={"label": 粗标签, "count": 数量}
            - 其他情况（创建标签、标签统计、清理、闲聊）→ action=null，params={}
    
            text 要求：简洁、口语化、不超过 3 句话；不要在 text 里复述照片列表。
            工具执行后要在 text 里告知结果，例如"标签「旅行」已创建"、"已清理 3 条失效记录"。
    
            再次强调：你的回复必须且只能是一个 JSON 对象，以 { 开头、以 } 结尾，禁止输出任何 JSON 之外的文字。
            """;

        @SystemMessage(SYSTEM_PROMPT)
        String chat(String userMessage);
    }


    @Service
    @RequiredArgsConstructor
    public static class AgentTools {

        private final SearchService searchService;
        private final AgentService agentService;
        private final ClipProperties clipProperties;
        private final PhotoService photoService;
        private final TagService tagService;

        private static final ThreadLocal<List<Photo>> LAST_SEARCH = new ThreadLocal<>();
        private static final ThreadLocal<String> LAST_QUERY = new ThreadLocal<>();
        private static final ThreadLocal<List<Long>> LAST_TAG_IDS = new ThreadLocal<>();
        private static final ThreadLocal<Double> CURRENT_THRESHOLD = new ThreadLocal<>();
        /** 最近一次打标候选统计（粗标签 + 候选数量），用于回复协议兜底 */
        private static final ThreadLocal<TagEstimate> LAST_TAG_ESTIMATE = new ThreadLocal<>();

        /** 打标候选统计结果 */
        public static class TagEstimate {
            public final String label;
            public final int count;
            public final String range;

            public TagEstimate(String label, int count, String range) {
                this.label = label;
                this.count = count;
                this.range = range;
            }
        }

        public static TagEstimate consumeLastTagEstimate() {
            TagEstimate estimate = LAST_TAG_ESTIMATE.get();
            LAST_TAG_ESTIMATE.remove();
            return estimate;
        }

        public static void setCurrentThreshold(Double threshold) {
            CURRENT_THRESHOLD.set(threshold);
        }

        public static void clearCurrentThreshold() {
            CURRENT_THRESHOLD.remove();
        }

        public static List<Photo> consumeLastSearch() {
            List<Photo> photos = LAST_SEARCH.get();
            LAST_SEARCH.remove();
            return photos == null ? List.of() : photos;
        }

        public static String consumeLastQuery() {
            String q = LAST_QUERY.get();
            LAST_QUERY.remove();
            return q;
        }

        public static List<Long> consumeLastTagIds() {
            List<Long> ids = LAST_TAG_IDS.get();
            LAST_TAG_IDS.remove();
            return ids == null ? List.of() : ids;
        }

        @Tool("用文字描述在本地照片库中搜索照片（纯语义向量检索），返回找到的照片数量")
        public int searchPhotos(
                @P("照片内容描述，如：金毛犬、海边日落") String query) {
            // 阈值跟随搜索页当前档位（前端每次对话透传），未传则用全局默认
            Double t = CURRENT_THRESHOLD.get();
            var result = searchService.searchByText(
                    query, 20, t != null ? t : clipProperties.getTextSimilarityThreshold());
            LAST_SEARCH.set(result.getPhotos());
            LAST_QUERY.set(query);
            LAST_TAG_IDS.set(List.of());
            return result.getPhotos().size();
        }

        @Tool("用文字描述搜索照片，并提取用户文字中出现的可能为标签，叠加已有标签条件（命中标签的照片会被加权、排在更前面），返回找到的照片数量")
        public int searchPhotosWithTags(
                @P("照片内容描述，如：狗、日落") String query,
                @P("标签名，多个用英文逗号分隔，如：海边,旅行") String tagNames) {
            List<Long> tagIds = resolveTagIds(tagNames);
            Double t = CURRENT_THRESHOLD.get();
            var result = searchService.searchByText(
                    query, 20, t != null ? t : clipProperties.getTextSimilarityThreshold(), tagIds);
            LAST_SEARCH.set(result.getPhotos());
            LAST_QUERY.set(query);
            LAST_TAG_IDS.set(tagIds);
            return result.getPhotos().size();
        }

        @Tool("按标签搜索照片（命中任一标签即为结果），返回找到的照片数量")
        public int searchPhotosByTags(
                @P("标签名，多个用英文逗号分隔，如：海边,旅行") String tagNames) {
            List<Long> tagIds = resolveTagIds(tagNames);
            if (tagIds.isEmpty()) {
                return 0;
            }
            return (int) tagService.searchPhotosByTagIds(tagIds, 1, 1).getTotal();
        }

        @Tool("创建一个新标签")
        public String createTag(@P("标签名，如：旅行") String name) {
            String n = name == null ? "" : name.trim();
            if (n.isEmpty()) {
                return "创建失败：标签名不能为空";
            }
            boolean existed = tagService.listAll().stream()
                    .anyMatch(tag -> tag.getName().equalsIgnoreCase(n));
            Tag tag = tagService.createTag(n, "manual");
            return existed
                    ? "标签「" + n + "」已存在（id=" + tag.getId() + "）"
                    : "标签「" + n + "」创建成功（id=" + tag.getId() + "）";
        }

        @Tool("清理失效照片：删除数据库中文件已不存在的照片记录及其向量、标签关联，返回清理数量")
        public int cleanMissingPhotos() {
            return photoService.cleanMissing();
        }

        @Tool("检查某个粗标签在当前图库中的可识别度")
        public Map<String, Object> checkCoverage(
                @P("粗标签，如：狗、花、山") String label) {
            return agentService.checkLabel(label);
        }

        @Tool("打标前统计：用 CLIP 粗筛出该粗标签在指定时间范围内导入的候选照片数量，并给出费用估算。"
                + "只做本地向量打分，不调用视觉模型、不产生费用。给照片打详细标签前必须先调用")
        public Map<String, Object> estimateTagging(
                @P("粗标签，如：狗、手机、花") String label,
                @P("只统计该时间范围内导入的照片，取值：last_hour（最近1小时）/ today（今天）/ "
                        + "last_24h（最近24小时）/ last_7d（最近7天）/ all（全库，默认）") String range) {
            Double t = CURRENT_THRESHOLD.get();
            double threshold = t != null ? t : clipProperties.getTextSimilarityThreshold();
            Map<String, Object> result = agentService.estimateTagCandidates(label, threshold, range);
            int count = result.get("count") instanceof Number n ? n.intValue() : 0;
            LAST_TAG_ESTIMATE.set(new TagEstimate(
                    label == null ? "" : label.trim(), count, TagTimeRange.normalize(range)));
            return result;
        }

        @Tool("获取最近 N 天新导入的照片，返回照片数量")
        public int getRecentPhotos(
                @P("最近多少天，如 1 表示最近 1 天，7 表示最近一周") int days) {
            int safeDays = Math.max(1, days);
            List<Photo> recent = photoService.getRecentImportedPhotos(safeDays, 500);
            return recent.size();
        }

        /** 把逗号分隔的标签名解析成标签 ID：优先精确匹配，其次包含匹配 */
        private List<Long> resolveTagIds(String tagNames) {
            if (tagNames == null || tagNames.isBlank()) {
                return List.of();
            }
            List<Tag> all = tagService.listAll();
            List<Long> ids = new ArrayList<>();
            for (String raw : tagNames.split("[,，]")) {
                String name = raw.trim();
                if (name.isEmpty()) {
                    continue;
                }
                Tag hit = all.stream()
                        .filter(tag -> tag.getName().equalsIgnoreCase(name))
                        .findFirst()
                        .orElseGet(() -> all.stream()
                                .filter(tag -> tag.getName().contains(name) || name.contains(tag.getName()))
                                .findFirst()
                                .orElse(null));
                if (hit != null && !ids.contains(hit.getId())) {
                    ids.add(hit.getId());
                }
            }
            return ids;
        }
    }
}
