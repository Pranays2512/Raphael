// actions/ActionExecutor.java - Production Action Execution Engine
package ReadingEngine.actions;

import ReadingEngine.ai.AIAgent;
import ReadingEngine.database.TaskDatabase;
import com.google.gson.*;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * Executes UI automation actions by calling C++ native operations
 * Provides high-level Java interface to low-level C++ implementations
 */
public class ActionExecutor {

    // ========================================================================
    // CONFIGURATION
    // ========================================================================
    private static final String CPP_EXECUTOR_PATH = "cpp_actions.exe";
    private static final String ACTION_PIPE = "\\\\.\\pipe\\ActionExecutionPipe";
    private static final int ACTION_TIMEOUT_MS = 10000;
    private static final int MAX_RETRIES = 3;
    private static final boolean ENABLE_VERIFICATION = true;

    // ========================================================================
    // STATE
    // ========================================================================
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    private final TaskDatabase database;
    private final ExecutorService executor = Executors.newFixedThreadPool(4);

    private int totalActions = 0;
    private int successfulActions = 0;
    private int failedActions = 0;

    // ========================================================================
    // ACTION MODELS
    // ========================================================================

    public static class ActionRequest {
        String actionType;
        String target;
        Map<String, String> parameters;
        int timeout;
        boolean verifyResult;

        public ActionRequest(String actionType, String target) {
            this.actionType = actionType;
            this.target = target;
            this.parameters = new HashMap<>();
            this.timeout = ACTION_TIMEOUT_MS;
            this.verifyResult = ENABLE_VERIFICATION;
        }
    }

    public static class ActionResult {
        boolean success;
        String message;
        Map<String, Object> data;
        long executionTimeMs;
        String error;

        public ActionResult(boolean success, String message) {
            this.success = success;
            this.message = message;
            this.data = new HashMap<>();
        }
    }

    public static class ElementMatch {
        int elementId;
        String text;
        String type;
        int x, y, w, h;
        double confidenceScore;

        @Override
        public String toString() {
            return String.format("[%d] %s '%s' @ (%d,%d) [%.1f%%]",
                    elementId, type, text, x, y, confidenceScore * 100);
        }
    }

    // ========================================================================
    // CONSTRUCTOR
    // ========================================================================

    public ActionExecutor(TaskDatabase database) {
        this.database = database;
        verifyExecutable();
        System.out.println("✓ Action Executor initialized");
    }

    private void verifyExecutable() {
        File exe = new File(CPP_EXECUTOR_PATH);
        if (!exe.exists()) {
            System.err.println("⚠ Warning: " + CPP_EXECUTOR_PATH + " not found");
            System.err.println("  Place cpp_actions.exe in the same directory");
        }
    }

    // ========================================================================
    // HIGH-LEVEL ACTION METHODS
    // ========================================================================

    /**
     * Execute a complete task plan step by step
     */
    public ExecutionReport executeTaskPlan(AIAgent.TaskPlan plan, String uiContext) {
        System.out.println("\n" + "=".repeat(60));
        System.out.println("  EXECUTING TASK PLAN");
        System.out.println("=".repeat(60));
        System.out.println("Objective: " + plan.objective);
        System.out.println("Steps: " + plan.steps.size());

        ExecutionReport report = new ExecutionReport(plan);
        long taskStartTime = System.currentTimeMillis();

        for (int i = 0; i < plan.steps.size(); i++) {
            AIAgent.TaskPlan.Step step = plan.steps.get(i);

            System.out.printf("\n[STEP %d/%d] %s on '%s'\n",
                    i + 1, plan.steps.size(), step.action, step.target);

            long stepStartTime = System.currentTimeMillis();
            ActionResult result = executeStep(step, uiContext);
            long stepDuration = System.currentTimeMillis() - stepStartTime;

            report.recordStep(step, result, stepDuration);

            if (result.success) {
                System.out.println("✓ Step completed: " + result.message);
            } else {
                System.out.println("✗ Step failed: " + result.message);

                // Try fallback actions
                if (step.fallbackActions != null && !step.fallbackActions.isEmpty()) {
                    System.out.println("→ Attempting fallback actions...");
                    boolean fallbackSuccess = executeFallbacks(step, uiContext, report);

                    if (!fallbackSuccess) {
                        System.out.println("✗ All fallbacks failed. Aborting task.");
                        break;
                    }
                } else {
                    System.out.println("✗ No fallback actions available. Aborting task.");
                    break;
                }
            }

            // Small delay between steps
            if (i < plan.steps.size() - 1) {
                try {
                    Thread.sleep(500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        long taskDuration = System.currentTimeMillis() - taskStartTime;
        report.finalize(taskDuration);

        // Save to database
        if (database != null) {
            database.saveTaskExecution(plan, report);
        }

        System.out.println("\n" + report);
        return report;
    }

    /**
     * Execute a single step
     */
    public ActionResult executeStep(AIAgent.TaskPlan.Step step, String uiContext) {
        totalActions++;

        try {
            // Find target element in UI
            ElementMatch match = findElement(step.target, uiContext);

            if (match == null) {
                failedActions++;
                return new ActionResult(false,
                        "Could not find element: " + step.target);
            }

            System.out.printf("  Found: %s\n", match);

            // Execute action via C++
            ActionRequest request = new ActionRequest(step.action, step.target);
            request.parameters = step.parameters != null ?
                    step.parameters : new HashMap<>();
            request.parameters.put("elementId", String.valueOf(match.elementId));
            request.parameters.put("x", String.valueOf(match.x + match.w / 2));
            request.parameters.put("y", String.valueOf(match.y + match.h / 2));

            ActionResult result = executeCppAction(request);

            if (result.success) {
                successfulActions++;
            } else {
                failedActions++;
            }

            return result;

        } catch (Exception e) {
            failedActions++;
            System.err.println("✗ Exception during step execution: " + e.getMessage());
            return new ActionResult(false, "Exception: " + e.getMessage());
        }
    }

    /**
     * Execute fallback actions
     */
    private boolean executeFallbacks(AIAgent.TaskPlan.Step step,
                                     String uiContext, ExecutionReport report) {
        for (String fallback : step.fallbackActions) {
            System.out.println("  Trying: " + fallback);

            AIAgent.TaskPlan.Step fallbackStep = new AIAgent.TaskPlan.Step();
            fallbackStep.action = extractAction(fallback);
            fallbackStep.target = step.target;
            fallbackStep.expectedOutcome = "Fallback successful";

            ActionResult result = executeStep(fallbackStep, uiContext);

            if (result.success) {
                System.out.println("✓ Fallback succeeded");
                report.recordFallback(fallback, result);
                return true;
            }
        }

        return false;
    }

    // ========================================================================
    // ELEMENT FINDING
    // ========================================================================

    /**
     * Find UI element matching target description
     */
    private ElementMatch findElement(String target, String uiContext) {
        System.out.println("  Searching for: " + target);

        try {
            // Parse UI context (assume SCHEMA format from CoordinateMap)
            List<ElementMatch> candidates = parseUIContext(uiContext);

            // Score candidates
            ElementMatch bestMatch = null;
            double bestScore = 0.0;

            for (ElementMatch candidate : candidates) {
                double score = calculateMatchScore(target, candidate);

                if (score > bestScore && score > 0.5) { // Minimum 50% confidence
                    bestScore = score;
                    bestMatch = candidate;
                }
            }

            if (bestMatch != null) {
                bestMatch.confidenceScore = bestScore;
            }

            return bestMatch;

        } catch (Exception e) {
            System.err.println("✗ Error finding element: " + e.getMessage());
            return null;
        }
    }

    private List<ElementMatch> parseUIContext(String uiContext) {
        List<ElementMatch> elements = new ArrayList<>();

        try {
            // Parse SCHEMA format
            String[] lines = uiContext.split("\n");
            int elementId = 1;

            for (String line : lines) {
                if (line.trim().isEmpty() || line.startsWith("#") ||
                        line.startsWith("##") || line.startsWith("---")) {
                    continue;
                }

                // Parse line: ID|CAT|TYPE|TEXT|POS|SIZE|FLAGS
                String[] parts = line.split("\\|");
                if (parts.length >= 6) {
                    try {
                        ElementMatch match = new ElementMatch();
                        match.elementId = elementId++;
                        match.type = parts[2].trim();
                        match.text = parts[3].trim();

                        // Parse position
                        String[] pos = parts[4].split(",");
                        match.x = Integer.parseInt(pos[0].trim());
                        match.y = Integer.parseInt(pos[1].trim());

                        // Parse size
                        String[] size = parts[5].split("x");
                        match.w = Integer.parseInt(size[0].trim());
                        match.h = Integer.parseInt(size[1].trim());

                        elements.add(match);
                    } catch (Exception e) {
                        // Skip malformed lines
                    }
                }
            }

        } catch (Exception e) {
            System.err.println("✗ Error parsing UI context: " + e.getMessage());
        }

        return elements;
    }

    private double calculateMatchScore(String target, ElementMatch element) {
        double score = 0.0;
        String targetLower = target.toLowerCase();
        String textLower = element.text.toLowerCase();

        // Exact match
        if (textLower.equals(targetLower)) {
            return 1.0;
        }

        // Contains match
        if (textLower.contains(targetLower)) {
            score += 0.8;
        } else if (targetLower.contains(textLower)) {
            score += 0.6;
        }

        // Word overlap
        String[] targetWords = targetLower.split("\\s+");
        String[] textWords = textLower.split("\\s+");

        int commonWords = 0;
        for (String tw : targetWords) {
            for (String ew : textWords) {
                if (tw.equals(ew) || tw.contains(ew) || ew.contains(tw)) {
                    commonWords++;
                    break;
                }
            }
        }

        if (targetWords.length > 0) {
            score += 0.5 * ((double) commonWords / targetWords.length);
        }

        return Math.min(score, 1.0);
    }

    // ========================================================================
    // C++ INTEGRATION
    // ========================================================================

    /**
     * Execute action via C++ executable
     */
    private ActionResult executeCppAction(ActionRequest request) {
        long startTime = System.currentTimeMillis();

        try {
            // Build command line
            List<String> command = new ArrayList<>();
            command.add(CPP_EXECUTOR_PATH);
            command.add("--action");
            command.add(request.actionType);
            command.add("--target");
            command.add(request.target);

            // Add parameters
            for (Map.Entry<String, String> param : request.parameters.entrySet()) {
                command.add("--" + param.getKey());
                command.add(param.getValue());
            }

            System.out.println("  Executing: " + String.join(" ", command));

            // Execute process
            ProcessBuilder pb = new ProcessBuilder(command);
            pb.redirectErrorStream(true);
            Process process = pb.start();

            // Read output
            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append("\n");
                }
            }

            // Wait for completion
            boolean completed = process.waitFor(request.timeout, TimeUnit.MILLISECONDS);

            if (!completed) {
                process.destroyForcibly();
                return new ActionResult(false, "Action timed out after " +
                        request.timeout + "ms");
            }

            int exitCode = process.exitValue();
            long duration = System.currentTimeMillis() - startTime;

            ActionResult result = new ActionResult(
                    exitCode == 0,
                    exitCode == 0 ? "Action completed" : "Action failed with code " + exitCode
            );
            result.executionTimeMs = duration;
            result.data.put("output", output.toString());
            result.data.put("exitCode", exitCode);

            return result;

        } catch (IOException e) {
            System.err.println("✗ Failed to execute C++ action: " + e.getMessage());
            ActionResult result = new ActionResult(false,
                    "IO Error: " + e.getMessage());
            result.error = e.getMessage();
            return result;

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            ActionResult result = new ActionResult(false, "Action interrupted");
            result.error = "Interrupted";
            return result;
        }
    }

    // ========================================================================
    // SPECIFIC ACTIONS
    // ========================================================================

    public ActionResult click(String target, String uiContext) {
        AIAgent.TaskPlan.Step step = new AIAgent.TaskPlan.Step();
        step.action = "click";
        step.target = target;
        step.expectedOutcome = "Element clicked";
        return executeStep(step, uiContext);
    }

    public ActionResult type(String target, String text, String uiContext) {
        AIAgent.TaskPlan.Step step = new AIAgent.TaskPlan.Step();
        step.action = "type";
        step.target = target;
        step.parameters = new HashMap<>();
        step.parameters.put("text", text);
        step.expectedOutcome = "Text entered";
        return executeStep(step, uiContext);
    }

    public ActionResult select(String target, String option, String uiContext) {
        AIAgent.TaskPlan.Step step = new AIAgent.TaskPlan.Step();
        step.action = "select";
        step.target = target;
        step.parameters = new HashMap<>();
        step.parameters.put("option", option);
        step.expectedOutcome = "Option selected";
        return executeStep(step, uiContext);
    }

    public ActionResult scroll(String direction, int amount) {
        AIAgent.TaskPlan.Step step = new AIAgent.TaskPlan.Step();
        step.action = "scroll";
        step.target = direction;
        step.parameters = new HashMap<>();
        step.parameters.put("amount", String.valueOf(amount));
        step.expectedOutcome = "Page scrolled";

        ActionRequest request = new ActionRequest("scroll", direction);
        request.parameters = step.parameters;
        return executeCppAction(request);
    }

    // ========================================================================
    // EXECUTION REPORT
    // ========================================================================

    public static class ExecutionReport {
        AIAgent.TaskPlan plan;
        List<StepResult> stepResults = new ArrayList<>();
        List<String> fallbacksUsed = new ArrayList<>();
        long totalDurationMs;
        boolean completed;
        int successfulSteps;
        int failedSteps;

        public ExecutionReport(AIAgent.TaskPlan plan) {
            this.plan = plan;
        }

        void recordStep(AIAgent.TaskPlan.Step step, ActionResult result, long durationMs) {
            stepResults.add(new StepResult(step, result, durationMs));
            if (result.success) {
                successfulSteps++;
            } else {
                failedSteps++;
            }
        }

        void recordFallback(String fallback, ActionResult result) {
            if (result.success) {
                fallbacksUsed.add(fallback);
                successfulSteps++;
                failedSteps--;
            }
        }

        void finalize(long totalDuration) {
            this.totalDurationMs = totalDuration;
            this.completed = failedSteps == 0;
        }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder();
            sb.append("=".repeat(60)).append("\n");
            sb.append("  EXECUTION REPORT\n");
            sb.append("=".repeat(60)).append("\n");
            sb.append("Objective: ").append(plan.objective).append("\n");
            sb.append("Status: ").append(completed ? "✓ COMPLETED" : "✗ FAILED").append("\n");
            sb.append("Duration: ").append(totalDurationMs).append(" ms\n");
            sb.append("Steps: ").append(successfulSteps).append(" successful, ");
            sb.append(failedSteps).append(" failed\n");

            if (!fallbacksUsed.isEmpty()) {
                sb.append("Fallbacks used: ").append(fallbacksUsed.size()).append("\n");
            }

            sb.append("\nSTEP DETAILS:\n");
            for (int i = 0; i < stepResults.size(); i++) {
                StepResult sr = stepResults.get(i);
                sb.append(String.format("  %d. %s %s '%s' - %s (%d ms)\n",
                        i + 1,
                        sr.result.success ? "✓" : "✗",
                        sr.step.action,
                        sr.step.target,
                        sr.result.message,
                        sr.durationMs));
            }

            sb.append("=".repeat(60));
            return sb.toString();
        }

        static class StepResult {
            AIAgent.TaskPlan.Step step;
            ActionResult result;
            long durationMs;

            StepResult(AIAgent.TaskPlan.Step step, ActionResult result, long durationMs) {
                this.step = step;
                this.result = result;
                this.durationMs = durationMs;
            }
        }
    }

    // ========================================================================
    // UTILITIES
    // ========================================================================

    private String extractAction(String fallback) {
        String lower = fallback.toLowerCase();
        if (lower.contains("click")) return "click";
        if (lower.contains("type")) return "type";
        if (lower.contains("wait")) return "wait";
        if (lower.contains("scroll")) return "scroll";
        return "click"; // Default
    }

    public void printStatistics() {
        System.out.println("\n" + "=".repeat(60));
        System.out.println("  ACTION EXECUTOR STATISTICS");
        System.out.println("=".repeat(60));
        System.out.printf("Total Actions:         %d\n", totalActions);
        System.out.printf("Successful:            %d\n", successfulActions);
        System.out.printf("Failed:                %d\n", failedActions);
        System.out.printf("Success Rate:          %.1f%%\n",
                totalActions > 0 ? 100.0 * successfulActions / totalActions : 0);
        System.out.println("=".repeat(60));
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