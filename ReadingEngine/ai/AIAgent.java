// ai/AIAgent.java - Production AI Orchestration Engine
package ReadingEngine.ai;

import com.google.gson.*;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;

/**
 * Production-Grade AI Agent for UI Automation
 * Integrates Claude API for intelligent task planning and execution
 */
public class AIAgent {

    // ========================================================================
    // CONFIGURATION
    // ========================================================================
    private static final String CLAUDE_API_ENDPOINT = "https://api.anthropic.com/v1/messages";
    private static final String CLAUDE_MODEL = "claude-sonnet-4-20250514";
    private static final int MAX_TOKENS = 4096;
    private static final int API_TIMEOUT_MS = 60000;
    private static final int MAX_RETRIES = 3;
    private static final boolean ENABLE_MEMORY = true;

    // ========================================================================
    // STATE
    // ========================================================================
    private final String apiKey;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    private final List<Message> conversationHistory = new ArrayList<>();
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private AgentMemory memory = new AgentMemory();

    // Statistics
    private int totalRequests = 0;
    private int successfulRequests = 0;
    private int failedRequests = 0;
    private long totalTokensUsed = 0;

    // ========================================================================
    // MODELS
    // ========================================================================

    static class Message {
        String role;
        String content;

        Message(String role, String content) {
            this.role = role;
            this.content = content;
        }
    }

    static class AIRequest {
        String model;
        int max_tokens;
        List<Message> messages;
        double temperature = 0.7;

        AIRequest(String model, int maxTokens, List<Message> messages) {
            this.model = model;
            this.max_tokens = maxTokens;
            this.messages = messages;
        }
    }

    static class AIResponse {
        String id;
        String type;
        String role;
        List<ContentBlock> content;
        String model;
        String stop_reason;
        Usage usage;

        static class ContentBlock {
            String type;
            String text;
        }

        static class Usage {
            int input_tokens;
            int output_tokens;
        }

        String getTextContent() {
            if (content == null || content.isEmpty()) return "";
            return content.stream()
                    .filter(block -> "text".equals(block.type))
                    .map(block -> block.text)
                    .collect(Collectors.joining("\n"));
        }
    }

    static class TaskPlan {
        String objective;
        List<Step> steps;
        String reasoning;

        static class Step {
            int stepNumber;
            String action;
            String target;
            Map<String, String> parameters;
            String expectedOutcome;
            List<String> fallbackActions;
        }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder();
            sb.append("OBJECTIVE: ").append(objective).append("\n\n");
            sb.append("REASONING: ").append(reasoning).append("\n\n");
            sb.append("EXECUTION PLAN:\n");
            for (Step step : steps) {
                sb.append(String.format("  %d. %s on '%s'\n",
                        step.stepNumber, step.action, step.target));
                if (step.parameters != null && !step.parameters.isEmpty()) {
                    sb.append("     Parameters: ").append(step.parameters).append("\n");
                }
                sb.append("     Expected: ").append(step.expectedOutcome).append("\n");
            }
            return sb.toString();
        }
    }

    // ========================================================================
    // CONSTRUCTOR
    // ========================================================================

    public AIAgent(String apiKey) {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new IllegalArgumentException("API key cannot be null or empty");
        }
        this.apiKey = apiKey;
        System.out.println("✓ AI Agent initialized with Claude Sonnet 4");
    }

    // ========================================================================
    // CORE AI METHODS
    // ========================================================================

    /**
     * Process user command and generate execution plan
     */
    public TaskPlan processCommand(String userCommand, String uiContext) {
        System.out.println("\n" + "=".repeat(60));
        System.out.println("  AI AGENT: ANALYZING COMMAND");
        System.out.println("=".repeat(60));
        System.out.println("Command: " + userCommand);

        try {
            // Build system prompt for task planning
            String systemPrompt = buildPlanningPrompt();

            // Build user message with UI context
            String userMessage = buildUserMessage(userCommand, uiContext);

            // Get AI response
            AIResponse response = callClaudeAPI(systemPrompt, userMessage);

            if (response == null) {
                return createFallbackPlan(userCommand);
            }

            // Parse response into task plan
            TaskPlan plan = parseTaskPlan(response.getTextContent(), userCommand);

            // Store in memory
            if (ENABLE_MEMORY) {
                memory.recordTask(userCommand, plan);
            }

            System.out.println("\n✓ Task plan generated successfully");
            System.out.println(plan);

            return plan;

        } catch (Exception e) {
            System.err.println("✗ Error processing command: " + e.getMessage());
            e.printStackTrace();
            return createFallbackPlan(userCommand);
        }
    }

    /**
     * Analyze execution result and determine next steps
     */
    public String analyzeResult(TaskPlan.Step executedStep, boolean success,
                                String actualOutcome, String updatedUIContext) {
        System.out.println("\n→ AI analyzing execution result...");

        try {
            String analysisPrompt = buildAnalysisPrompt(executedStep, success,
                    actualOutcome, updatedUIContext);

            AIResponse response = callClaudeAPI(
                    "You are an AI agent analyzing UI automation results. " +
                            "Provide clear, actionable next steps.",
                    analysisPrompt
            );

            if (response != null) {
                return response.getTextContent();
            }

        } catch (Exception e) {
            System.err.println("✗ Error analyzing result: " + e.getMessage());
        }

        return success ?
                "Step completed successfully. Proceeding to next step." :
                "Step failed. Attempting fallback action.";
    }

    /**
     * Handle errors and suggest recovery actions
     */
    public List<String> suggestRecoveryActions(String error, String context) {
        System.out.println("\n→ AI suggesting recovery actions...");

        try {
            String prompt = String.format(
                    "ERROR OCCURRED: %s\n\nCONTEXT: %s\n\n" +
                            "Suggest 3 recovery actions in JSON array format: " +
                            "[\"action1\", \"action2\", \"action3\"]",
                    error, context
            );

            AIResponse response = callClaudeAPI(
                    "You are an error recovery assistant. Suggest practical recovery actions.",
                    prompt
            );

            if (response != null) {
                return parseRecoveryActions(response.getTextContent());
            }

        } catch (Exception e) {
            System.err.println("✗ Error getting recovery suggestions: " + e.getMessage());
        }

        return Arrays.asList(
                "Retry the last action",
                "Click on a different element",
                "Wait and refresh the UI scan"
        );
    }

    // ========================================================================
    // CLAUDE API INTERACTION
    // ========================================================================

    private AIResponse callClaudeAPI(String systemPrompt, String userMessage) {
        totalRequests++;

        for (int attempt = 1; attempt <= MAX_RETRIES; attempt++) {
            try {
                System.out.printf("→ Calling Claude API (attempt %d/%d)...\n",
                        attempt, MAX_RETRIES);

                // Prepare request
                List<Message> messages = new ArrayList<>(conversationHistory);
                messages.add(new Message("user", userMessage));

                AIRequest request = new AIRequest(CLAUDE_MODEL, MAX_TOKENS, messages);

                // Make HTTP request
                URL url = new URL(CLAUDE_API_ENDPOINT);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setRequestProperty("x-api-key", apiKey);
                conn.setRequestProperty("anthropic-version", "2023-06-01");
                conn.setDoOutput(true);
                conn.setConnectTimeout(API_TIMEOUT_MS);
                conn.setReadTimeout(API_TIMEOUT_MS);

                // Add system message if provided
                if (systemPrompt != null && !systemPrompt.isEmpty()) {
                    conn.setRequestProperty("anthropic-system", systemPrompt);
                }

                // Send request
                try (OutputStream os = conn.getOutputStream()) {
                    byte[] input = gson.toJson(request).getBytes(StandardCharsets.UTF_8);
                    os.write(input, 0, input.length);
                }

                // Read response
                int responseCode = conn.getResponseCode();

                if (responseCode == 200) {
                    try (BufferedReader br = new BufferedReader(
                            new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                        StringBuilder response = new StringBuilder();
                        String line;
                        while ((line = br.readLine()) != null) {
                            response.append(line);
                        }

                        AIResponse aiResponse = gson.fromJson(
                                response.toString(), AIResponse.class);

                        // Update statistics
                        if (aiResponse.usage != null) {
                            totalTokensUsed += aiResponse.usage.input_tokens +
                                    aiResponse.usage.output_tokens;
                        }

                        // Update conversation history
                        conversationHistory.add(new Message("user", userMessage));
                        conversationHistory.add(new Message("assistant",
                                aiResponse.getTextContent()));

                        // Keep history manageable (last 10 messages)
                        if (conversationHistory.size() > 20) {
                            conversationHistory.subList(0,
                                    conversationHistory.size() - 20).clear();
                        }

                        successfulRequests++;
                        System.out.println("✓ API call successful");

                        return aiResponse;
                    }
                } else {
                    try (BufferedReader br = new BufferedReader(
                            new InputStreamReader(conn.getErrorStream(), StandardCharsets.UTF_8))) {
                        StringBuilder error = new StringBuilder();
                        String line;
                        while ((line = br.readLine()) != null) {
                            error.append(line);
                        }
                        System.err.printf("✗ API error %d: %s\n",
                                responseCode, error.toString());
                    }

                    if (attempt < MAX_RETRIES) {
                        Thread.sleep(1000 * attempt); // Exponential backoff
                    }
                }

            } catch (Exception e) {
                System.err.printf("✗ API call failed: %s\n", e.getMessage());
                if (attempt < MAX_RETRIES) {
                    try {
                        Thread.sleep(1000 * attempt);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
        }

        failedRequests++;
        return null;
    }

    // ========================================================================
    // PROMPT ENGINEERING
    // ========================================================================

    private String buildPlanningPrompt() {
        return "You are an expert UI automation agent. Your role is to:\n" +
                "1. Analyze user commands and UI contexts\n" +
                "2. Create precise, executable action plans\n" +
                "3. Identify the correct UI elements to interact with\n" +
                "4. Handle edge cases and provide fallback strategies\n\n" +
                "AVAILABLE ACTIONS:\n" +
                "- click: Click on buttons, links, or elements\n" +
                "- type: Enter text into input fields\n" +
                "- select: Choose options from dropdowns\n" +
                "- check/uncheck: Toggle checkboxes\n" +
                "- scroll: Scroll to reveal elements\n" +
                "- wait: Wait for elements to load\n" +
                "- navigate: Navigate to different windows/tabs\n\n" +
                "Respond with a structured JSON plan including:\n" +
                "- objective: What the user wants to accomplish\n" +
                "- reasoning: Why this plan will work\n" +
                "- steps: Array of action steps with targets and parameters";
    }

    private String buildUserMessage(String userCommand, String uiContext) {
        StringBuilder sb = new StringBuilder();
        sb.append("USER COMMAND: ").append(userCommand).append("\n\n");
        sb.append("CURRENT UI STATE:\n");
        sb.append(uiContext).append("\n\n");

        if (ENABLE_MEMORY && memory.hasHistory()) {
            sb.append("RELEVANT PAST ACTIONS:\n");
            sb.append(memory.getRelevantHistory(userCommand)).append("\n\n");
        }

        sb.append("Generate a detailed execution plan in JSON format with this structure:\n");
        sb.append("{\n");
        sb.append("  \"objective\": \"clear statement of goal\",\n");
        sb.append("  \"reasoning\": \"explanation of approach\",\n");
        sb.append("  \"steps\": [\n");
        sb.append("    {\n");
        sb.append("      \"stepNumber\": 1,\n");
        sb.append("      \"action\": \"click|type|select|check|scroll|wait|navigate\",\n");
        sb.append("      \"target\": \"exact text or identifier of UI element\",\n");
        sb.append("      \"parameters\": {\"key\": \"value\"},\n");
        sb.append("      \"expectedOutcome\": \"what should happen\",\n");
        sb.append("      \"fallbackActions\": [\"alternative if primary fails\"]\n");
        sb.append("    }\n");
        sb.append("  ]\n");
        sb.append("}\n");

        return sb.toString();
    }

    private String buildAnalysisPrompt(TaskPlan.Step step, boolean success,
                                       String actualOutcome, String uiContext) {
        StringBuilder sb = new StringBuilder();
        sb.append("EXECUTED STEP:\n");
        sb.append("Action: ").append(step.action).append("\n");
        sb.append("Target: ").append(step.target).append("\n");
        sb.append("Expected: ").append(step.expectedOutcome).append("\n\n");

        sb.append("RESULT:\n");
        sb.append("Success: ").append(success).append("\n");
        sb.append("Actual Outcome: ").append(actualOutcome).append("\n\n");

        sb.append("UPDATED UI STATE:\n");
        sb.append(uiContext).append("\n\n");

        sb.append("Analyze the result and provide:\n");
        sb.append("1. Whether the step achieved its goal\n");
        sb.append("2. Any unexpected outcomes\n");
        sb.append("3. Recommended next action (proceed/retry/abort/fallback)\n");

        return sb.toString();
    }

    // ========================================================================
    // PARSING
    // ========================================================================

    private TaskPlan parseTaskPlan(String aiResponse, String originalCommand) {
        try {
            // Try to extract JSON from response
            String json = extractJSON(aiResponse);

            if (json != null) {
                JsonObject obj = gson.fromJson(json, JsonObject.class);

                TaskPlan plan = new TaskPlan();
                plan.objective = obj.has("objective") ?
                        obj.get("objective").getAsString() : originalCommand;
                plan.reasoning = obj.has("reasoning") ?
                        obj.get("reasoning").getAsString() : "AI-generated plan";
                plan.steps = new ArrayList<>();

                if (obj.has("steps") && obj.get("steps").isJsonArray()) {
                    JsonArray stepsArray = obj.getAsJsonArray("steps");
                    for (JsonElement stepElem : stepsArray) {
                        if (stepElem.isJsonObject()) {
                            JsonObject stepObj = stepElem.getAsJsonObject();
                            TaskPlan.Step step = parseStep(stepObj);
                            if (step != null) {
                                plan.steps.add(step);
                            }
                        }
                    }
                }

                if (!plan.steps.isEmpty()) {
                    return plan;
                }
            }

        } catch (Exception e) {
            System.err.println("✗ Error parsing AI response: " + e.getMessage());
        }

        // Fallback: try to create plan from text
        return createFallbackPlan(originalCommand);
    }

    private TaskPlan.Step parseStep(JsonObject stepObj) {
        try {
            TaskPlan.Step step = new TaskPlan.Step();
            step.stepNumber = stepObj.has("stepNumber") ?
                    stepObj.get("stepNumber").getAsInt() : 0;
            step.action = stepObj.has("action") ?
                    stepObj.get("action").getAsString() : "click";
            step.target = stepObj.has("target") ?
                    stepObj.get("target").getAsString() : "";
            step.expectedOutcome = stepObj.has("expectedOutcome") ?
                    stepObj.get("expectedOutcome").getAsString() : "";

            if (stepObj.has("parameters") && stepObj.get("parameters").isJsonObject()) {
                step.parameters = new HashMap<>();
                JsonObject params = stepObj.getAsJsonObject("parameters");
                for (String key : params.keySet()) {
                    step.parameters.put(key, params.get(key).getAsString());
                }
            }

            if (stepObj.has("fallbackActions") &&
                    stepObj.get("fallbackActions").isJsonArray()) {
                step.fallbackActions = new ArrayList<>();
                JsonArray fallbacks = stepObj.getAsJsonArray("fallbackActions");
                for (JsonElement fb : fallbacks) {
                    step.fallbackActions.add(fb.getAsString());
                }
            }

            return step;

        } catch (Exception e) {
            System.err.println("✗ Error parsing step: " + e.getMessage());
            return null;
        }
    }

    private String extractJSON(String text) {
        // Find JSON block in markdown or plain text
        int start = text.indexOf("{");
        int end = text.lastIndexOf("}");

        if (start >= 0 && end > start) {
            return text.substring(start, end + 1);
        }

        return null;
    }

    private List<String> parseRecoveryActions(String text) {
        try {
            // Try to find JSON array
            int start = text.indexOf("[");
            int end = text.lastIndexOf("]");

            if (start >= 0 && end > start) {
                String json = text.substring(start, end + 1);
                JsonArray arr = gson.fromJson(json, JsonArray.class);
                List<String> actions = new ArrayList<>();
                for (JsonElement elem : arr) {
                    actions.add(elem.getAsString());
                }
                return actions;
            }
        } catch (Exception e) {
            // Ignore and use fallback
        }

        // Fallback: split by lines
        return Arrays.stream(text.split("\n"))
                .map(String::trim)
                .filter(s -> !s.isEmpty() && !s.startsWith("{") && !s.startsWith("}"))
                .limit(3)
                .collect(Collectors.toList());
    }

    private TaskPlan createFallbackPlan(String command) {
        TaskPlan plan = new TaskPlan();
        plan.objective = command;
        plan.reasoning = "Fallback plan created due to AI parsing failure";
        plan.steps = new ArrayList<>();

        // Create simple click plan
        TaskPlan.Step step = new TaskPlan.Step();
        step.stepNumber = 1;
        step.action = "click";
        step.target = extractTargetFromCommand(command);
        step.expectedOutcome = "Element clicked successfully";
        step.fallbackActions = Arrays.asList("Wait and retry", "Scroll to element");

        plan.steps.add(step);
        return plan;
    }

    private String extractTargetFromCommand(String command) {
        // Simple heuristic: look for quoted text or last word
        int quoteStart = command.indexOf('"');
        int quoteEnd = command.lastIndexOf('"');

        if (quoteStart >= 0 && quoteEnd > quoteStart) {
            return command.substring(quoteStart + 1, quoteEnd);
        }

        String[] words = command.split("\\s+");
        return words[words.length - 1];
    }

    // ========================================================================
    // MEMORY MANAGEMENT
    // ========================================================================

    static class AgentMemory {
        private final List<TaskRecord> taskHistory = new ArrayList<>();
        private final Map<String, Integer> actionFrequency = new HashMap<>();

        static class TaskRecord {
            String command;
            TaskPlan plan;
            long timestamp;
            boolean successful;

            TaskRecord(String command, TaskPlan plan) {
                this.command = command;
                this.plan = plan;
                this.timestamp = System.currentTimeMillis();
            }
        }

        void recordTask(String command, TaskPlan plan) {
            taskHistory.add(new TaskRecord(command, plan));

            // Track action frequency
            for (TaskPlan.Step step : plan.steps) {
                actionFrequency.merge(step.action, 1, Integer::sum);
            }

            // Keep only last 50 tasks
            if (taskHistory.size() > 50) {
                taskHistory.remove(0);
            }
        }

        boolean hasHistory() {
            return !taskHistory.isEmpty();
        }

        String getRelevantHistory(String currentCommand) {
            // Find similar past commands
            List<TaskRecord> relevant = taskHistory.stream()
                    .filter(record -> isSimilar(record.command, currentCommand))
                    .limit(3)
                    .collect(Collectors.toList());

            if (relevant.isEmpty()) {
                return "No relevant history found.";
            }

            StringBuilder sb = new StringBuilder();
            for (TaskRecord record : relevant) {
                sb.append("- ").append(record.command)
                        .append(" (").append(record.successful ? "✓" : "✗").append(")\n");
            }
            return sb.toString();
        }

        private boolean isSimilar(String cmd1, String cmd2) {
            String[] words1 = cmd1.toLowerCase().split("\\s+");
            String[] words2 = cmd2.toLowerCase().split("\\s+");

            Set<String> set1 = new HashSet<>(Arrays.asList(words1));
            Set<String> set2 = new HashSet<>(Arrays.asList(words2));

            set1.retainAll(set2);
            return set1.size() >= 2; // At least 2 common words
        }
    }

    // ========================================================================
    // UTILITIES
    // ========================================================================

    public void printStatistics() {
        System.out.println("\n" + "=".repeat(60));
        System.out.println("  AI AGENT STATISTICS");
        System.out.println("=".repeat(60));
        System.out.printf("Total API Requests:    %d\n", totalRequests);
        System.out.printf("Successful:            %d\n", successfulRequests);
        System.out.printf("Failed:                %d\n", failedRequests);
        System.out.printf("Total Tokens Used:     %,d\n", totalTokensUsed);
        System.out.printf("Tasks in Memory:       %d\n", memory.taskHistory.size());
        System.out.println("=".repeat(60));
    }

    public void clearHistory() {
        conversationHistory.clear();
        System.out.println("✓ Conversation history cleared");
    }

    public void shutdown() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}