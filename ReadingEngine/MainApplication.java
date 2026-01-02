// MainApplication.java - Complete AI Agent Orchestrator
package ReadingEngine;

import ReadingEngine.ai.AIAgent;
import ReadingEngine.actions.ActionExecutor;
import ReadingEngine.coordinates.CoordinateMap;
import ReadingEngine.database.TaskDatabase;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * Main application orchestrating the complete AI agent system
 * Integrates: UI scanning (C++), AI planning (Claude), Action execution (C++), Database
 */
public class MainApplication {

    // ========================================================================
    // CONFIGURATION
    // ========================================================================
    private static final String VERSION = "1.0.0";
    private static final boolean INTERACTIVE_MODE = true;
    private static final boolean CONTINUOUS_MODE = false;
    private static final int SCAN_INTERVAL_MS = 2000;

    // ========================================================================
    // COMPONENTS
    // ========================================================================
    private final AIAgent aiAgent;
    private final ActionExecutor actionExecutor;
    private final CoordinateMap coordinateMap;
    private final TaskDatabase database;
    private final Scanner scanner;

    // State
    private String currentUIContext = "";
    private long currentUIHash = 0;
    private boolean running = true;

    // ========================================================================
    // CONSTRUCTOR
    // ========================================================================

    public MainApplication(String claudeApiKey) {
        System.out.println("\n" + "█".repeat(60));
        System.out.println("  AI AGENT SYSTEM v" + VERSION);
        System.out.println("  Production-Grade UI Automation with Claude");
        System.out.println("█".repeat(60));

        System.out.println("\n→ Initializing components...\n");

        // Initialize database first
        this.database = new TaskDatabase();

        // Initialize AI agent
        this.aiAgent = new AIAgent(claudeApiKey);

        // Initialize action executor
        this.actionExecutor = new ActionExecutor(database);

        // Initialize coordinate mapper
        this.coordinateMap = new CoordinateMap();

        // Scanner for user input
        this.scanner = new Scanner(System.in);

        System.out.println("\n✓ All components initialized successfully\n");
    }

    // ========================================================================
    // MAIN EXECUTION LOOP
    // ========================================================================

    /**
     * Start the agent system
     */
    public void start() {
        printWelcomeMessage();

        if (CONTINUOUS_MODE) {
            runContinuousMode();
        } else if (INTERACTIVE_MODE) {
            runInteractiveMode();
        } else {
            runSingleTaskMode();
        }
    }

    /**
     * Interactive mode - user enters commands one by one
     */
    private void runInteractiveMode() {
        System.out.println("\n" + "=".repeat(60));
        System.out.println("  INTERACTIVE MODE");
        System.out.println("=".repeat(60));
        System.out.println("\nEnter commands to automate tasks.");
        System.out.println("Type 'help' for available commands, 'quit' to exit.\n");

        while (running) {
            try {
                System.out.print("\n> ");
                String input = scanner.nextLine().trim();

                if (input.isEmpty()) continue;

                // Handle system commands
                if (handleSystemCommand(input)) {
                    continue;
                }

                // Process as automation task
                processTask(input);

            } catch (Exception e) {
                System.err.println("\n✗ Error: " + e.getMessage());
                e.printStackTrace();
            }
        }
    }

    /**
     * Continuous mode - monitors UI and executes pre-defined rules
     */
    private void runContinuousMode() {
        System.out.println("\n" + "=".repeat(60));
        System.out.println("  CONTINUOUS MONITORING MODE");
        System.out.println("=".repeat(60));
        System.out.println("\nMonitoring UI for automation opportunities...");
        System.out.println("Press Ctrl+C to stop.\n");

        while (running) {
            try {
                // Scan UI
                scanUI();

                // Check for automation triggers
                checkAutomationTriggers();

                // Wait before next scan
                Thread.sleep(SCAN_INTERVAL_MS);

            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                System.err.println("\n✗ Error in continuous mode: " + e.getMessage());
            }
        }
    }

    /**
     * Single task mode - execute one task and exit
     */
    private void runSingleTaskMode() {
        System.out.print("\nEnter task: ");
        String task = scanner.nextLine().trim();

        if (!task.isEmpty()) {
            processTask(task);
        }
    }

    // ========================================================================
    // TASK PROCESSING
    // ========================================================================

    /**
     * Process a complete automation task
     */
    private void processTask(String userCommand) {
        System.out.println("\n" + "█".repeat(60));
        System.out.println("  PROCESSING TASK");
        System.out.println("█".repeat(60));
        System.out.println("Command: " + userCommand);

        long taskStartTime = System.currentTimeMillis();

        try {
            // STEP 1: Scan current UI state
            System.out.println("\n" + "=".repeat(60));
            System.out.println("  STEP 1: SCANNING UI");
            System.out.println("=".repeat(60));

            boolean scanSuccess = scanUI();
            if (!scanSuccess) {
                System.err.println("✗ Failed to scan UI. Aborting task.");
                return;
            }

            // STEP 2: AI generates execution plan
            System.out.println("\n" + "=".repeat(60));
            System.out.println("  STEP 2: AI PLANNING");
            System.out.println("=".repeat(60));

            AIAgent.TaskPlan plan = aiAgent.processCommand(userCommand, currentUIContext);

            if (plan == null || plan.steps.isEmpty()) {
                System.err.println("✗ AI failed to generate a valid plan. Aborting.");
                return;
            }

            // Confirm execution with user
            if (!confirmExecution(plan)) {
                System.out.println("\n⚠ Task cancelled by user");
                return;
            }

            // STEP 3: Execute the plan
            System.out.println("\n" + "=".repeat(60));
            System.out.println("  STEP 3: EXECUTING PLAN");
            System.out.println("=".repeat(60));

            ActionExecutor.ExecutionReport report = actionExecutor.executeTaskPlan(
                    plan, currentUIContext);

            // STEP 4: Post-execution analysis
            System.out.println("\n" + "=".repeat(60));
            System.out.println("  STEP 4: POST-EXECUTION ANALYSIS");
            System.out.println("=".repeat(60));

            analyzeExecution(plan, report);

            long taskDuration = System.currentTimeMillis() - taskStartTime;

            // Final report
            System.out.println("\n" + "█".repeat(60));
            System.out.println("  TASK COMPLETED");
            System.out.println("█".repeat(60));
            System.out.printf("Total Duration: %.2fs\n", taskDuration / 1000.0);
            System.out.printf("Status: %s\n", report.completed ? "✓ SUCCESS" : "✗ PARTIAL");
            System.out.printf("Steps Completed: %d/%d\n",
                    report.successfulSteps, plan.steps.size());
            System.out.println("█".repeat(60));

        } catch (Exception e) {
            System.err.println("\n✗ Fatal error during task processing: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * Scan UI and update current state
     */
    private boolean scanUI() {
        System.out.println("→ Launching C++ UI scanner...");

        try {
            // Launch C++ scanner
            ProcessBuilder pb = new ProcessBuilder("read_ui_raw.exe");
            pb.redirectErrorStream(true);
            Process process = pb.start();

            // Wait for C++ to start and create pipe
            Thread.sleep(1000);

            // Read from pipe using CoordinateMap
            boolean success = coordinateMap.readFromPipe();

            if (!success) {
                System.err.println("✗ Failed to read UI data from C++");
                return false;
            }

            // Wait for process to complete
            int exitCode = process.waitFor();
            if (exitCode != 0) {
                System.err.println("⚠ C++ scanner exited with code: " + exitCode);
            }

            // Get UI context in SCHEMA format
            currentUIContext = coordinateMap.encodeSchemaFormat("Current scan");

            // Update hash
            if (coordinateMap.metadata != null) {
                currentUIHash = coordinateMap.metadata.hash;
            }

            System.out.println("✓ UI scan completed");
            System.out.printf("  Elements: %d actionable, %d informational\n",
                    coordinateMap.actionableElements.size(),
                    coordinateMap.informationalElements.size());

            return true;

        } catch (Exception e) {
            System.err.println("✗ Error scanning UI: " + e.getMessage());
            e.printStackTrace();
            return false;
        }
    }

    /**
     * Confirm execution with user
     */
    private boolean confirmExecution(AIAgent.TaskPlan plan) {
        System.out.println("\n" + "-".repeat(60));
        System.out.println("EXECUTION PLAN:");
        System.out.println("-".repeat(60));
        System.out.println(plan);
        System.out.println("-".repeat(60));

        System.out.print("\nProceed with execution? (y/n): ");
        String response = scanner.nextLine().trim().toLowerCase();

        return response.equals("y") || response.equals("yes");
    }

    /**
     * Analyze execution results
     */
    private void analyzeExecution(AIAgent.TaskPlan plan,
                                  ActionExecutor.ExecutionReport report) {
        if (report.completed) {
            System.out.println("✓ All steps completed successfully!");

            // Rescan UI to verify state
            System.out.println("\n→ Rescanning UI to verify final state...");
            scanUI();

            // AI analyzes result
            if (report.stepResults.size() > 0) {
                ActionExecutor.ExecutionReport.StepResult lastStep =
                        report.stepResults.get(report.stepResults.size() - 1);

                String analysis = aiAgent.analyzeResult(
                        lastStep.step,
                        lastStep.result.success,
                        lastStep.result.message,
                        currentUIContext
                );

                System.out.println("\nAI Analysis:");
                System.out.println(analysis);
            }

        } else {
            System.out.println("⚠ Task partially completed with failures");

            // Get recovery suggestions
            String error = String.format("Failed at step %d/%d",
                    report.failedSteps, plan.steps.size());

            List<String> suggestions = aiAgent.suggestRecoveryActions(
                    error, currentUIContext);

            System.out.println("\nRecovery Suggestions:");
            for (int i = 0; i < suggestions.size(); i++) {
                System.out.printf("  %d. %s\n", i + 1, suggestions.get(i));
            }
        }
    }

    /**
     * Check for automation triggers in continuous mode
     */
    private void checkAutomationTriggers() {
        // Example: Auto-fill forms, auto-click popups, etc.
        // This would contain custom business logic

        // For now, just log the monitoring
        System.out.print(".");
    }

    // ========================================================================
    // SYSTEM COMMANDS
    // ========================================================================

    private boolean handleSystemCommand(String command) {
        String cmd = command.toLowerCase();

        switch (cmd) {
            case "help":
                printHelp();
                return true;

            case "quit":
            case "exit":
                shutdown();
                return true;

            case "scan":
                scanUI();
                coordinateMap.printCategorizedElements();
                return true;

            case "stats":
                printStatistics();
                return true;

            case "history":
                printHistory();
                return true;

            case "clear":
                aiAgent.clearHistory();
                System.out.println("✓ Conversation history cleared");
                return true;

            case "export":
                exportCurrentUI();
                return true;

            default:
                return false;
        }
    }

    private void printHelp() {
        System.out.println("\n" + "=".repeat(60));
        System.out.println("  AVAILABLE COMMANDS");
        System.out.println("=".repeat(60));
        System.out.println("\nAutomation Commands:");
        System.out.println("  Just type what you want to do in natural language");
        System.out.println("  Examples:");
        System.out.println("    - Click the login button");
        System.out.println("    - Type 'hello' in the search box");
        System.out.println("    - Fill out the registration form");
        System.out.println("    - Open the settings menu");

        System.out.println("\nSystem Commands:");
        System.out.println("  scan      - Scan current UI state");
        System.out.println("  stats     - Show system statistics");
        System.out.println("  history   - Show task history");
        System.out.println("  clear     - Clear AI conversation history");
        System.out.println("  export    - Export current UI scan");
        System.out.println("  help      - Show this help message");
        System.out.println("  quit      - Exit the application");
        System.out.println("=".repeat(60));
    }

    private void printStatistics() {
        System.out.println("\n" + "=".repeat(60));
        System.out.println("  SYSTEM STATISTICS");
        System.out.println("=".repeat(60));

        aiAgent.printStatistics();
        actionExecutor.printStatistics();

        try {
            database.printStatistics();
        } catch (Exception e) {
            System.err.println("✗ Error loading database stats: " + e.getMessage());
        }
    }

    private void printHistory() {
        try {
            System.out.println("\n" + "=".repeat(60));
            System.out.println("  RECENT TASK HISTORY");
            System.out.println("=".repeat(60));

            List<TaskDatabase.TaskSummary> recent = database.getRecentTasks(10);

            if (recent.isEmpty()) {
                System.out.println("\nNo tasks in history yet.");
            } else {
                for (TaskDatabase.TaskSummary task : recent) {
                    System.out.println(task);
                }
            }

            System.out.println("=".repeat(60));

        } catch (Exception e) {
            System.err.println("✗ Error loading history: " + e.getMessage());
        }
    }

    private void exportCurrentUI() {
        if (currentUIContext.isEmpty()) {
            System.out.println("⚠ No UI scan available. Run 'scan' first.");
            return;
        }

        try {
            String filename = "ui_export_" + System.currentTimeMillis() + ".txt";
            coordinateMap.exportToFile("schema", "Export", filename);
        } catch (Exception e) {
            System.err.println("✗ Export failed: " + e.getMessage());
        }
    }

    // ========================================================================
    // LIFECYCLE
    // ========================================================================

    private void printWelcomeMessage() {
        System.out.println("\n┌" + "─".repeat(58) + "┐");
        System.out.println("│  READY FOR COMMANDS                                      │");
        System.out.println("│                                                          │");
        System.out.println("│  • Just describe what you want to do in natural language│");
        System.out.println("│  • The AI will plan and execute the task automatically  │");
        System.out.println("│  • Type 'help' for more options                         │");
        System.out.println("└" + "─".repeat(58) + "┘");
    }

    private void shutdown() {
        System.out.println("\n→ Shutting down...");

        running = false;

        // Cleanup components
        aiAgent.shutdown();
        actionExecutor.shutdown();
        database.close();
        scanner.close();

        System.out.println("✓ Shutdown complete. Goodbye!");
        System.exit(0);
    }

    // ========================================================================
    // MAIN ENTRY POINT
    // ========================================================================

    public static void main(String[] args) {
        // Check for API key
        String apiKey = System.getenv("CLAUDE_API_KEY");

        if (apiKey == null || apiKey.trim().isEmpty()) {
            System.err.println("ERROR: CLAUDE_API_KEY environment variable not set");
            System.err.println("\nPlease set your Claude API key:");
            System.err.println("  Windows: set CLAUDE_API_KEY=your-key-here");
            System.err.println("  Linux/Mac: export CLAUDE_API_KEY=your-key-here");
            System.exit(1);
        }

        try {
            // Create and start application
            MainApplication app = new MainApplication(apiKey);
            app.start();

        } catch (Exception e) {
            System.err.println("\n✗ Fatal error: " + e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }
}