package javaapplication2;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;

/**
 * CodeMentor DS 後端版：以 JDK 內建 HttpServer 暴露原本的資料結構核心
 */
public class CodeMentorDS {

    static class Question {
        int id;
        String topic;
        String prompt;
        String answer;
        String[] hints;

        Question(int id, String topic, String prompt, String answer, String hint1, String hint2) {
            this.id = id;
            this.topic = topic;
            this.prompt = prompt;
            this.answer = answer;
            this.hints = new String[]{
                "【醒目提示 1 / 2：思考方向引導】 " + hint1,
                "【醒目提示 2 / 2：結構提醒引導】 " + hint2
            };
        }
    }

    static class AttemptRecord {
        int questionId;
        String topic;
        String userAnswer;
        boolean correct;
        int hintsUsed;

        AttemptRecord(int questionId, String topic, String userAnswer, boolean correct, int hintsUsed) {
            this.questionId = questionId;
            this.topic = topic;
            this.userAnswer = userAnswer;
            this.correct = correct;
            this.hintsUsed = hintsUsed;
        }
    }

    static class BracketNode {
        char symbol;
        int line;
        int depth;

        BracketNode(char symbol, int line, int depth) {
            this.symbol = symbol;
            this.line = line;
            this.depth = depth;
        }
    }

    private final Map<Integer, Question> questionBank = new HashMap<>();
    private final Deque<Integer> practiceQueue = new ArrayDeque<>();
    private final Deque<Integer> undoStack = new ArrayDeque<>();
    private final Set<Integer> masteredSet = new HashSet<>();
    private final Set<String> weaknessTags = new TreeSet<>();
    private final List<AttemptRecord> attemptHistory = new ArrayList<>();
    private final Map<String, int[]> topicStats = new HashMap<>();
    private final Map<Character, Character> bracketRules = new HashMap<>();
    private int currentHintIndex = 0;

    public CodeMentorDS() {
        bracketRules.put(')', '(');
        bracketRules.put(']', '[');
        bracketRules.put('}', '{');
        initQuestionBank();
    }

    private void initQuestionBank() {
        addQuestion(new Question(1, "Stack",
                "依序執行 push(10)、push(20)、pop()、push(30)、peek() 後，\n堆疊頂端元素為何？目前堆疊內共有幾個元素？（格式：值,數量）",
                "30,2",
                "Stack 遵循「後進先出 (LIFO)」原則，pop() 會移除最後放入的元素；peek() 僅查看頂端元素，不會將資料移除！",
                "追蹤狀態：push(10)->[10], push(20)->[10,20], pop()->[10], push(30)->[10,30]。"));
        addQuestion(new Question(2, "Queue",
                "依序執行 offer(5)、offer(8)、poll()、offer(12) 後，\n佇列最前端 (front) 的元素為何？",
                "8",
                "Queue 遵循「先進先出 (FIFO)」原則，poll() 會移除最早加入的元素。",
                "追蹤狀態：offer(5)->[5], offer(8)->[5,8], poll()->[8], offer(12)->[8,12]。"));
        addQuestion(new Question(3, "Set",
                "將陣列 {3, 5, 3, 2, 5, 8} 依序加入 HashSet 後，集合的 size() 為多少？",
                "4",
                "Set 的核心特性是「元素不重複」，重複加入相同數值不會增加集合大小。",
                "扣除重複的 3 與 5，集合內只剩 {2, 3, 5, 8}。"));
        addQuestion(new Question(4, "Map",
                "在 HashMap 中依序執行 put(\"A\", 1)、put(\"B\", 2)、put(\"A\", 9) 後，\nget(\"A\") 的回傳值為何？",
                "9",
                "Map 以 Key-Value 對應儲存，同一個 Key 只能對應到一個 Value。",
                "當 put() 傳入已存在的 Key 時，新的 Value 會覆蓋舊的 Value。"));
        addQuestion(new Question(5, "List",
                "在 ArrayList 中依序 add(\"X\")、add(\"Y\")、add(1, \"Z\") 後，\n索引 index=1 的元素為何？",
                "Z",
                "List 是有順序且支援索引插隊的清單，index 從 0 開始計算。",
                "原本 [\"X\", \"Y\"]，在索引 1 插入 \"Z\" 後，\"Y\" 會往後移一格變成 [\"X\", \"Z\", \"Y\"]。"));
    }

    private void addQuestion(Question q) {
        questionBank.put(q.id, q);
        practiceQueue.offerLast(q.id);
    }

    public synchronized String diagnoseCode(String rawCode) {
        String[] rawLines = rawCode.replace("\r\n", "\n").replace("\r", "\n").split("\n", -1);
        List<String> lines = new ArrayList<>();
        for (String line : rawLines) {
            if (line.trim().equalsIgnoreCase("end")) {
                break;
            }
            lines.add(line);
        }

        Deque<BracketNode> stack = new ArrayDeque<>();
        int maxDepth = 0;

        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            int currentLine = i + 1;
            for (int j = 0; j < line.length(); j++) {
                char c = line.charAt(j);
                if (c == '(' || c == '[' || c == '{') {
                    int depth = stack.size() + 1;
                    maxDepth = Math.max(maxDepth, depth);
                    stack.push(new BracketNode(c, currentLine, depth));
                } else if (bracketRules.containsKey(c)) {
                    char expectedOpen = bracketRules.get(c);
                    if (stack.isEmpty()) {
                        return diagJson(false, currentLine, maxDepth, lines.size(),
                                "發現多餘右括號",
                                String.format("遇到右括號 '%c'，但堆疊為空（找不到對應的 '%c'）", c, expectedOpen),
                                String.format("請刪除第 %d 行多餘的 '%c'，或補上對應的左括號 '%c'。", currentLine, c, expectedOpen));
                    } else if (stack.peek().symbol != expectedOpen) {
                        BracketNode top = stack.peek();
                        return diagJson(false, currentLine, maxDepth, lines.size(),
                                "發現括號不匹配",
                                String.format("遇到右括號 '%c'，但堆疊頂端期待閉合的是 '%c' (第 %d 行)", c, top.symbol, top.line),
                                String.format("請檢查第 %d 行 '%c' 附近是否遺漏對應的右括號。", top.line, top.symbol));
                    } else {
                        stack.pop();
                    }
                }
            }
        }

        if (!stack.isEmpty()) {
            BracketNode unclosed = stack.peek();
            return diagJson(false, unclosed.line, maxDepth, lines.size(),
                    "發現未閉合括號",
                    String.format("左括號 '%c' 至程式碼結束仍未閉合（巢狀深度：%d）", unclosed.symbol, unclosed.depth),
                    "請在對應區塊尾端補上閉合括號。");
        }

        return diagJson(true, 0, maxDepth, lines.size(),
                "括號全部正確配對！",
                String.format("共掃描 %d 行，最大巢狀層級：%d 層", lines.size(), maxDepth),
                "程式碼括號結構完整無誤。");
    }

    private String diagJson(boolean ok, int line, int maxDepth, int totalLines, String title, String reason, String suggestion) {
        return String.format(
                "{\"ok\":%b,\"line\":%d,\"maxDepth\":%d,\"totalLines\":%d,\"title\":\"%s\",\"reason\":\"%s\",\"suggestion\":\"%s\"}",
                ok, line, maxDepth, totalLines, esc(title), esc(reason), esc(suggestion));
    }

    public void startServer(int port) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);

        server.createContext("/", ex -> {
            Path p = Paths.get("index.html");
            if (!Files.exists(p)) {
                send(ex, 404, "text/plain; charset=UTF-8", "找不到 index.html");
                return;
            }
            byte[] data = Files.readAllBytes(p);
            ex.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8");
            ex.sendResponseHeaders(200, data.length);
            try (OutputStream os = ex.getResponseBody()) { os.write(data); }
        });

        server.createContext("/api/diagnose", ex -> {
            cors(ex);
            if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) { ex.sendResponseHeaders(204, -1); return; }
            String code = readBody(ex);
            send(ex, 200, "application/json; charset=UTF-8", diagnoseCode(code));
        });

        server.createContext("/api/state", ex -> {
            cors(ex);
            if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) { ex.sendResponseHeaders(204, -1); return; }
            send(ex, 200, "application/json; charset=UTF-8", buildStateJson());
        });

        server.createContext("/api/question/current", ex -> {
            cors(ex);
            if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) { ex.sendResponseHeaders(204, -1); return; }
            if (practiceQueue.isEmpty()) {
                send(ex, 200, "application/json; charset=UTF-8", "{\"done\":true,\"message\":\"所有題目皆已通關！\"}");
                return;
            }
            Question q = questionBank.get(practiceQueue.peekFirst());
            send(ex, 200, "application/json; charset=UTF-8", String.format(
                    "{\"done\":false,\"id\":%d,\"topic\":\"%s\",\"prompt\":\"%s\",\"remaining\":%d,\"hintsUsed\":%d}",
                    q.id, esc(q.topic), esc(q.prompt), practiceQueue.size() - 1, currentHintIndex));
        });

        server.createContext("/api/question/hint", ex -> {
            cors(ex);
            if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) { ex.sendResponseHeaders(204, -1); return; }
            Question q = questionBank.get(practiceQueue.peekFirst());
            if (q != null && currentHintIndex < q.hints.length) {
                String h = q.hints[currentHintIndex++];
                send(ex, 200, "application/json; charset=UTF-8",
                        String.format("{\"hasHint\":true,\"hint\":\"%s\",\"hintsUsed\":%d}", esc(h), currentHintIndex));
            } else {
                send(ex, 200, "application/json; charset=UTF-8", "{\"hasHint\":false,\"hint\":\"本題所有分級提示皆已顯示完畢。\"}");
            }
        });

        server.createContext("/api/question/answer", ex -> {
            cors(ex);
            if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) { ex.sendResponseHeaders(204, -1); return; }
            String ans = readBody(ex).trim();
            int qId = practiceQueue.pollFirst();
            Question q = questionBank.get(qId);
            boolean ok = ans.equalsIgnoreCase(q.answer);
            attemptHistory.add(new AttemptRecord(q.id, q.topic, ans, ok, currentHintIndex));
            topicStats.putIfAbsent(q.topic, new int[]{0, 0});
            topicStats.get(q.topic)[1]++;
            String msg;
            if (ok) {
                topicStats.get(q.topic)[0]++;
                masteredSet.add(q.id);
                undoStack.push(q.id);
                msg = "✔ 回答正確！已加入已通關集合 (Set)。";
            } else {
                practiceQueue.offerLast(q.id);
                weaknessTags.add(q.topic);
                undoStack.push(q.id);
                msg = "✘ 回答錯誤！已排入待複習佇列尾端 (Queue)。";
            }
            currentHintIndex = 0;
            send(ex, 200, "application/json; charset=UTF-8",
                    String.format("{\"correct\":%b,\"message\":\"%s\"}", ok, esc(msg)));
        });

        server.createContext("/api/question/undo", ex -> {
            cors(ex);
            if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) { ex.sendResponseHeaders(204, -1); return; }
            if (undoStack.isEmpty()) {
                send(ex, 200, "application/json; charset=UTF-8", "{\"ok\":false,\"message\":\"目前沒有上一題可返回。\"}");
                return;
            }
            int prevId = undoStack.pop();
            practiceQueue.remove(prevId);
            practiceQueue.offerFirst(prevId);
            masteredSet.remove(prevId);
            currentHintIndex = 0;
            send(ex, 200, "application/json; charset=UTF-8",
                    String.format("{\"ok\":true,\"message\":\"↩ 已返回上一題 (#%d)！\"}", prevId));
        });

        server.createContext("/api/reset", ex -> {
            cors(ex);
            if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) { ex.sendResponseHeaders(204, -1); return; }
            practiceQueue.clear(); undoStack.clear(); masteredSet.clear();
            weaknessTags.clear(); attemptHistory.clear(); topicStats.clear();
            currentHintIndex = 0;
            for (Integer id : questionBank.keySet()) practiceQueue.offerLast(id);
            send(ex, 200, "application/json; charset=UTF-8", "{\"ok\":true}");
        });

        server.setExecutor(null);
        server.start();
        System.out.println("CodeMentorDS 後端已啟動：http://localhost:" + port);
    }

    private String buildStateJson() {
        StringBuilder tags = new StringBuilder("[");
        int i = 0;
        for (String t : weaknessTags) { if (i++ > 0) tags.append(","); tags.append("\"").append(esc(t)).append("\""); }
        tags.append("]");

        StringBuilder q = new StringBuilder("[");
        i = 0;
        for (Integer id : practiceQueue) { if (i++ > 0) q.append(","); q.append(id); }
        q.append("]");

        StringBuilder hist = new StringBuilder("[");
        for (int j = 0; j < attemptHistory.size(); j++) {
            AttemptRecord r = attemptHistory.get(j);
            if (j > 0) hist.append(",");
            hist.append(String.format("{\"questionId\":%d,\"topic\":\"%s\",\"userAnswer\":\"%s\",\"correct\":%b,\"hintsUsed\":%d}",
                    r.questionId, esc(r.topic), esc(r.userAnswer), r.correct, r.hintsUsed));
        }
        hist.append("]");

        return String.format("{\"mastered\":%d,\"total\":%d,\"queueSize\":%d,\"queue\":%s,\"weaknessTags\":%s,\"history\":%s}",
                masteredSet.size(), questionBank.size(), practiceQueue.size(), q, tags, hist);
    }

    private static void cors(HttpExchange ex) {
        ex.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
        ex.getResponseHeaders().add("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
        ex.getResponseHeaders().add("Access-Control-Allow-Headers", "Content-Type");
    }

    private static String readBody(HttpExchange ex) throws IOException {
        try (BufferedReader br = new BufferedReader(new InputStreamReader(ex.getRequestBody(), StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append("\n");
            return sb.toString();
        }
    }

    private static void send(HttpExchange ex, int code, String type, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", type);
        ex.sendResponseHeaders(code, b.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(b); }
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r");
    }

    public static void main(String[] args) throws IOException {
        new CodeMentorDS().startServer(8080);
    }
}