package org.semanticaudit.cli;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.semanticaudit.ir.Facts;

/** Syntax checks must finish before any input is opened or any output is created. */
final class CommandHelp {
    private CommandHelp() {}

    private record Command(String name, int min, int max, String syntax, String details) {
        String usage() { return (name + " " + syntax).stripTrailing(); }
    }
    private static final String SOURCE = "<源码目录> <快照库.db>";
    private static final String MODEL = "<模型.json> <test.jsonl>";
    private static final String ENTRY = "java -jar semantic-audit.jar";
    private static final List<Command> COMMANDS = List.of(
            new Command("train",2,2,SOURCE,
                    "读取独立训练拆分，写入 SQLite 并输出 train 快照 JSONL。存在编译诊断时先修复再拟合。"),
            new Command("test",2,2,SOURCE,
                    "读取独立评估拆分，写入 SQLite 并输出 test 快照 JSONL。检查 problems 和未解析调用。"),
            new Command("batch",3,4,"<train|test> <模块目录> <缓存.db|-> [依赖清单.json]",
                    "输出对应快照 JSONL。一级目录为模块，用 - 禁用缓存。依赖清单须列全模块和依赖边，缺少依赖时改用联合解析。"),
            new Command("fit",1,1,"<train.jsonl>",
                    "读取无编译诊断的训练快照，输出锁协议模型 JSON，供 evaluate 和 verify 使用。"),
            new Command("evaluate",2,2,MODEL,
                    "读取 fit 模型和独立测试快照，输出 A/B/C 共现对照 JSON。按路径判定请用 verify。"),
            new Command("verify",2,4,MODEL+" [预算 [缓存目录]] [--summary <新文件.json>]",
                    """
                    读取 fit 模型和独立测试快照。每方法节点访问预算为正整数，默认 4096。省略目录时禁用证明缓存。
                    输出锁站点 JSONL，每个获取点各有 D 和 Proposed 一行。unknown 表示证据不足，abstained 表示弃判。
                    stderr 包含运行摘要。--summary 另存摘要到不存在的新文件。零站点时用 report 读取摘要。
                    coverage 为 all_unresolved 时检查依赖，budget_exhausted 表示预算耗尽。"""),
            new Command("business-fit",1,2,"<train.jsonl> [本地词向量.json]",
                    "读取训练快照，输出业务模型 JSON。可指定离线词向量表。"),
            new Command("business-evaluate",2,3,MODEL+" [本地词向量.json]",
                    "读取 business-fit 模型和独立测试快照，输出角色与站点 JSON。词向量表须与训练时一致。"),
            new Command("transfer-fit",1,1,"<train.jsonl>",
                    "读取训练快照，输出迁移实验模型 JSON，冻结角色、规则和训练频次。"),
            new Command("transfer-evaluate",2,2,MODEL,
                    "读取 transfer-fit 模型和独立测试快照，输出各策略的角色和调用站点 JSON。标签另行评分。"),
            new Command("reliability-fit",1,1,"<train.jsonl>",
                    "读取训练快照，输出时序约束与字段绑定模型 JSON。"),
            new Command("reliability-evaluate",2,2,MODEL,
                    "读取 reliability-fit 模型和独立测试快照，输出按方法、义务和策略划分的 JSON。"),
            new Command("counter-compare",2,2,"<test.jsonl> <受控样本.jar>",
                    "读取同源的测试快照和普通样本 JAR，输出计数读写效果对照 JSON。需有共同的 JVM 方法签名。"),
            new Command("jar-stats",1,Integer.MAX_VALUE,
                    "<归档> [--compare <test.jsonl>] [--release <8..26>] [--dependency <依赖.jar>]...",
                    """
                    只读统计归档结构，输出 JSON。默认读取视图为 Java 21。--compare 指定无诊断的独立源码快照。
                    --dependency 可重复，最多 64 个，只索引声明。inventory_error 的 ordinal 为 0 表示主包，依赖从 1 起算。
                    检查 stage 和 reason，区分缺失、损坏和预算限制。结构统计不提供漏洞结论。"""),
            new Command("report",1,Integer.MAX_VALUE,"<报告.json 或 .jsonl>...",
                    """
                    输出统一报告 JSON。可输入锁站点或运行摘要、业务、Web、历史、规模及 P9/P10 预测。
                    评分用 P9/P10/P17 的 scores.json，归档用 P18 的 quality.json。每份输入须完整且内容不重复。"""),
            new Command("web-pilot",1,Integer.MAX_VALUE,"<受控 Web 依赖.jar>...",
                    "从项目根目录读取 fixtures/web/src 的固定样本和显式依赖，输出静态轨迹 JSON。缺配置保留 unknown。"),
            new Command("history",0,0,"",
                    "从项目根目录按 experiments/history.csv 校验 .semantic-audit/history 下的本地历史源码包，输出前端统计 JSONL。")
    );

    private static Command find(String name) {
        return COMMANDS.stream().filter(c -> c.name.equals(name)).findFirst().orElse(null);
    }

    private static boolean help(String token) {
        return token.equals("--help") || token.equals("-h");
    }

    static boolean show(String[] args, OutputStream out) throws IOException {
        String version = Objects.requireNonNullElse(Main.class.getPackage().getImplementationVersion(), "development");
        String product = "SemanticAudit " + version;
        if (args.length == 1 && args[0].equals("--version")) {
            out.write((product + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            return true;
        }
        if (args.length == 0 || args.length > 2 || !help(args[args.length-1])) return false;
        var text = new StringBuilder(product).append(" · Java 离线分析 · IR v").append(Facts.VERSION).append('\n');
        if (args.length == 1) {
            text.append("用法  ").append(ENTRY).append(" <命令> [参数]\n")
                    .append("查看版本  ").append(ENTRY).append(" --version\n")
                    .append("查看单项帮助  ").append(ENTRY).append(" <命令> --help  或使用 -h\n\n");
            for (var command : COMMANDS) text.append("  ").append(command.usage()).append('\n');
            text.append("\n锁实验先用 train 和 test 分拆提取，再用 fit 拟合、verify 判定、report 汇总。\n")
                    .append("归档结构盘点使用 jar-stats。静态路径和统计异常需人工复核。\n");
        } else {
            var command = find(args[0]);
            if (command == null) return false;
            text.append("用法  ").append(ENTRY).append(' ').append(command.usage()).append("\n\n")
                    .append(command.details).append('\n');
            if (Set.of("train","test","batch").contains(command.name))
                text.append("源码使用 UTF-8。仅传一个拆分，不含 oracle。数据库置于输入树外已有目录中。\n");
            if (command.syntax.contains(".jsonl") && !command.name.equals("report"))
                text.append("快照和模型需来自同一 JDK 和兼容版本。升级后重新提取与拟合。\n");
        }
        text.append("\n标准输出 stdout 使用 UTF-8，可用 > 保存到独立文件。诊断写入 stderr。\n")
                .append("退出码 0 表示命令完成或显示帮助，1 表示运行失败，2 表示命令或参数错误。\n")
                .append("完成时仍需核对覆盖范围、未知原因及未执行项。\n");
        out.write(text.toString().getBytes(StandardCharsets.UTF_8));
        out.flush();
        return true;
    }

    static final class Usage extends IOException {
        Usage(String message) { super(message); }
    }

    static void validate(String[] args) throws Usage {
        if (args.length == 0) throw new Usage("缺少命令");
        var cmd = find(args[0]);
        if (cmd == null) throw new Usage("未知命令 " + args[0]);
        int count = args.length-1;
        if (cmd.name.equals("verify") && count >= 4 && args[count-1].equals("--summary")) {
            operand(args[count]);
            count -= 2;
        }
        if (count < cmd.min || count > cmd.max) throw new Usage("用法  " + cmd.usage());
        if (cmd.name.equals("jar-stats")) {
            if (count % 2 != 1) throw new Usage("归档选项需要对应的值");
            operand(args[1]);
            var seen = new HashSet<String>();
            for (int i=2; i<args.length; i+=2) {
                String flag = args[i];
                if (!Set.of("--compare","--release","--dependency").contains(flag))
                    throw new Usage("未知归档选项 " + flag);
                if (!flag.equals("--dependency") && !seen.add(flag)) throw new Usage("选项重复 " + flag);
                operand(args[i+1]);
                if (flag.equals("--release")) integer(args[i+1],8,26,"--release 需要 8 至 26 的整数");
            }
            return;
        }
        for (int i=1; i<=count; i++) operand(args[i]);
        switch (cmd.name) {
            case "train","test" -> database(args[2]);
            case "batch" -> {
                if (!Set.of("train","test").contains(args[1])) throw new Usage("拆分须为 train 或 test");
                if (!args[3].equals("-")) database(args[3]);
            }
        }
    }

    static void validateBudget(String[] args) throws Usage {
        if (args.length >= 4 && !args[3].equals("--summary"))
            integer(args[3],1,Integer.MAX_VALUE,"节点访问预算须为正整数");
    }

    private static void operand(String value) throws Usage {
        if (value.isBlank() || value.startsWith("--") || value.equals("-h"))
            throw new Usage("缺少参数或选项位置错误 " + value);
    }

    private static void database(String path) throws Usage {
        if (!path.endsWith(".db")) throw new Usage("数据库文件名须以 .db 结尾");
    }

    private static void integer(String value, int min, int max, String message) throws Usage {
        try {
            int parsed = Integer.parseInt(value);
            if (parsed >= min && parsed <= max) return;
        } catch (NumberFormatException ignored) {
            // Report the same actionable range for invalid syntax and overflow.
        }
        throw new Usage(message);
    }

    static String hint(String[] args) {
        return args.length > 0 && find(args[0]) != null ? args[0] + " --help" : "--help";
    }

    static String explain(Exception e) {
        if (e instanceof NoSuchFileException) return "找不到文件或目录 " + e.getMessage();
        if (e instanceof FileAlreadyExistsException) return "文件已存在，请改用新路径 " + e.getMessage();
        if (e instanceof AccessDeniedException) return "无法访问，请检查读写权限 " + e.getMessage();
        return Objects.requireNonNullElse(e.getMessage(), e.getClass().getSimpleName());
    }
}
