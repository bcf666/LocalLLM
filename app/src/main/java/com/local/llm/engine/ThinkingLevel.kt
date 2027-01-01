package com.local.llm.engine

/**
 * 思考强度：控制模型在给出最终答案前投入的推理深度。
 * 通过系统指令注入提示词，无需模型本身支持原生 thinking 开关；
 * 若模型原生输出 ... / [think]...[/think]，对话界面会折叠展示。
 */
enum class ThinkingLevel(
    val key: String,
    val label: String,
    val shortLabel: String,
    val hint: String,
    val directive: String
) {
    OFF(
        key = "off",
        label = "关闭",
        shortLabel = "关闭",
        hint = "直接作答，不展示思考过程",
        directive = "请直接给出最终答案，不要输出任何思考过程、推理步骤或自我检查。回答保持简洁、准确。"
    ),
    LOW(
        key = "low",
        label = "低",
        shortLabel = "低",
        hint = "简要思考，快速作答",
        directive = "回答前只做最小限度的思考（一两句话组织要点即可），然后直接给出答案。"
    ),
    MEDIUM(
        key = "medium",
        label = "中",
        shortLabel = "中",
        hint = "先分析要点，再给出答案",
        directive = "回答前先简要分析问题的关键要点与约束，再给出条理清晰、准确完整的答案。"
    ),
    HIGH(
        key = "high",
        label = "高",
        shortLabel = "高",
        hint = "深入逐步推理，充分验证",
        directive = "回答前请进行深入、严谨的逐步推理：拆解问题、列出关键假设、逐步验证，确认无误后再给出最终答案。"
    );

    companion object {
        fun fromKey(key: String?): ThinkingLevel =
            entries.firstOrNull { it.key == key } ?: MEDIUM

        val DEFAULT = MEDIUM
    }
}
