// database/TaskDatabase.java - Production Task History Database
package ReadingEngine.database;

import ReadingEngine.ai.AIAgent;
import ReadingEngine.actions.ActionExecutor;
import com.google.gson.*;

import java.io.*;
import java.nio.file.*;
import java.sql.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;

/**
 * SQLite-based database for storing task execution history
 * Enables learning from past actions and performance analytics
 */
public class TaskDatabase {

    // ========================================================================
    // CONFIGURATION
    // ========================================================================
    private static final String DB_FILE = "task_history.db";
    private static final String BACKUP_DIR = "db_backups";
    private static final int MAX_HISTORY_DAYS = 90;
    private static final boolean AUTO_BACKUP = true;

    // ========================================================================
    // STATE
    // ========================================================================
    private Connection connection;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    private final ExecutorService asyncExecutor = Executors.newSingleThreadExecutor();

    // ========================================================================
    // INITIALIZATION
    // ========================================================================

    public TaskDatabase() {
        try {
            initializeDatabase();
            System.out.println("✓ Task database initialized: " + DB_FILE);
        } catch (SQLException e) {
            System.err.println("✗ Failed to initialize database: " + e.getMessage());
            e.printStackTrace();
        }
    }

    private void initializeDatabase() throws SQLException {
        // Load SQLite JDBC driver
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException e) {
            throw new SQLException("SQLite JDBC driver not found", e);
        }

        // Create database file if it doesn't exist
        connection = DriverManager.getConnection("jdbc:sqlite:" + DB_FILE);
        connection.setAutoCommit(true);

        createTables();
        createIndexes();

        if (AUTO_BACKUP) {
            scheduleAutoBackup();
        }
    }

    private void createTables() throws SQLException {
        try (Statement stmt = connection.createStatement()) {

            // Tasks table
            stmt.execute(
                    "CREATE TABLE IF NOT EXISTS tasks (" +
                            "  id INTEGER PRIMARY KEY AUTOINCREMENT," +
                            "  timestamp TEXT NOT NULL," +
                            "  command TEXT NOT NULL," +
                            "  objective TEXT NOT NULL," +
                            "  reasoning TEXT," +
                            "  total_steps INTEGER NOT NULL," +
                            "  successful_steps INTEGER NOT NULL," +
                            "  failed_steps INTEGER NOT NULL," +
                            "  duration_ms INTEGER NOT NULL," +
                            "  completed BOOLEAN NOT NULL," +
                            "  plan_json TEXT NOT NULL," +
                            "  report_json TEXT NOT NULL" +
                            ")"
            );

            // Steps table
            stmt.execute(
                    "CREATE TABLE IF NOT EXISTS steps (" +
                            "  id INTEGER PRIMARY KEY AUTOINCREMENT," +
                            "  task_id INTEGER NOT NULL," +
                            "  step_number INTEGER NOT NULL," +
                            "  action TEXT NOT NULL," +
                            "  target TEXT NOT NULL," +
                            "  parameters TEXT," +
                            "  expected_outcome TEXT," +
                            "  actual_outcome TEXT," +
                            "  success BOOLEAN NOT NULL," +
                            "  duration_ms INTEGER NOT NULL," +
                            "  fallback_used TEXT," +
                            "  FOREIGN KEY (task_id) REFERENCES tasks(id) ON DELETE CASCADE" +
                            ")"
            );

            // UI Snapshots table (for debugging and replay)
            stmt.execute(
                    "CREATE TABLE IF NOT EXISTS ui_snapshots (" +
                            "  id INTEGER PRIMARY KEY AUTOINCREMENT," +
                            "  task_id INTEGER NOT NULL," +
                            "  step_id INTEGER," +
                            "  timestamp TEXT NOT NULL," +
                            "  ui_hash INTEGER NOT NULL," +
                            "  ui_context TEXT NOT NULL," +
                            "  active_application TEXT," +
                            "  FOREIGN KEY (task_id) REFERENCES tasks(id) ON DELETE CASCADE," +
                            "  FOREIGN KEY (step_id) REFERENCES steps(id) ON DELETE CASCADE" +
                            ")"
            );

            // Performance metrics
            stmt.execute(
                    "CREATE TABLE IF NOT EXISTS metrics (" +
                            "  id INTEGER PRIMARY KEY AUTOINCREMENT," +
                            "  timestamp TEXT NOT NULL," +
                            "  metric_type TEXT NOT NULL," +
                            "  metric_name TEXT NOT NULL," +
                            "  metric_value REAL NOT NULL," +
                            "  context TEXT" +
                            ")"
            );

            // Element interactions (for learning)
            stmt.execute(
                    "CREATE TABLE IF NOT EXISTS element_interactions (" +
                            "  id INTEGER PRIMARY KEY AUTOINCREMENT," +
                            "  timestamp TEXT NOT NULL," +
                            "  element_type TEXT NOT NULL," +
                            "  element_text TEXT," +
                            "  action TEXT NOT NULL," +
                            "  success BOOLEAN NOT NULL," +
                            "  application TEXT," +
                            "  context_hash INTEGER" +
                            ")"
            );
        }
    }

    private void createIndexes() throws SQLException {
        try (Statement stmt = connection.createStatement()) {
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_tasks_timestamp ON tasks(timestamp)");
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_tasks_command ON tasks(command)");
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_steps_task_id ON steps(task_id)");
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_steps_action ON steps(action)");
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_ui_snapshots_task_id ON ui_snapshots(task_id)");
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_ui_snapshots_hash ON ui_snapshots(ui_hash)");
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_metrics_timestamp ON metrics(timestamp)");
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_element_interactions_timestamp ON element_interactions(timestamp)");
        }
    }

    // ========================================================================
    // TASK OPERATIONS
    // ========================================================================

    /**
     * Save task execution to database
     */
    public void saveTaskExecution(AIAgent.TaskPlan plan,
                                  ActionExecutor.ExecutionReport report) {
        asyncExecutor.submit(() -> {
            try {
                saveTaskExecutionSync(plan, report);
            } catch (SQLException e) {
                System.err.println("✗ Failed to save task: " + e.getMessage());
            }
        });
    }

    private void saveTaskExecutionSync(AIAgent.TaskPlan plan,
                                       ActionExecutor.ExecutionReport report)
            throws SQLException {

        connection.setAutoCommit(false);

        try {
            // Insert task
            String taskSql = "INSERT INTO tasks " +
                    "(timestamp, command, objective, reasoning, total_steps, " +
                    "successful_steps, failed_steps, duration_ms, completed, " +
                    "plan_json, report_json) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

            long taskId;
            try (PreparedStatement stmt = connection.prepareStatement(taskSql,
                    Statement.RETURN_GENERATED_KEYS)) {

                stmt.setString(1, getCurrentTimestamp());
                stmt.setString(2, plan.objective);
                stmt.setString(3, plan.objective);
                stmt.setString(4, plan.reasoning);
                stmt.setInt(5, plan.steps.size());
                stmt.setInt(6, report.successfulSteps);
                stmt.setInt(7, report.failedSteps);
                stmt.setLong(8, report.totalDurationMs);
                stmt.setBoolean(9, report.completed);
                stmt.setString(10, gson.toJson(plan));
                stmt.setString(11, gson.toJson(report));

                stmt.executeUpdate();

                try (ResultSet rs = stmt.getGeneratedKeys()) {
                    if (rs.next()) {
                        taskId = rs.getLong(1);
                    } else {
                        throw new SQLException("Failed to get task ID");
                    }
                }
            }

            // Insert steps
            String stepSql = "INSERT INTO steps " +
                    "(task_id, step_number, action, target, parameters, " +
                    "expected_outcome, actual_outcome, success, duration_ms, fallback_used) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

            try (PreparedStatement stmt = connection.prepareStatement(stepSql)) {
                for (int i = 0; i < report.stepResults.size(); i++) {
                    ActionExecutor.ExecutionReport.StepResult sr = report.stepResults.get(i);

                    stmt.setLong(1, taskId);
                    stmt.setInt(2, i + 1);
                    stmt.setString(3, sr.step.action);
                    stmt.setString(4, sr.step.target);
                    stmt.setString(5, gson.toJson(sr.step.parameters));
                    stmt.setString(6, sr.step.expectedOutcome);
                    stmt.setString(7, sr.result.message);
                    stmt.setBoolean(8, sr.result.success);
                    stmt.setLong(9, sr.durationMs);
                    stmt.setString(10, null); // Set if fallback was used

                    stmt.addBatch();
                }
                stmt.executeBatch();
            }

            connection.commit();
            System.out.println("✓ Task saved to database (ID: " + taskId + ")");

        } catch (SQLException e) {
            connection.rollback();
            throw e;
        } finally {
            connection.setAutoCommit(true);
        }
    }

    /**
     * Save UI snapshot
     */
    public void saveUISnapshot(long taskId, Long stepId, long uiHash,
                               String uiContext, String activeApp) {
        asyncExecutor.submit(() -> {
            try {
                String sql = "INSERT INTO ui_snapshots " +
                        "(task_id, step_id, timestamp, ui_hash, ui_context, active_application) " +
                        "VALUES (?, ?, ?, ?, ?, ?)";

                try (PreparedStatement stmt = connection.prepareStatement(sql)) {
                    stmt.setLong(1, taskId);
                    if (stepId != null) {
                        stmt.setLong(2, stepId);
                    } else {
                        stmt.setNull(2, Types.INTEGER);
                    }
                    stmt.setString(3, getCurrentTimestamp());
                    stmt.setLong(4, uiHash);
                    stmt.setString(5, uiContext);
                    stmt.setString(6, activeApp);

                    stmt.executeUpdate();
                }
            } catch (SQLException e) {
                System.err.println("✗ Failed to save UI snapshot: " + e.getMessage());
            }
        });
    }

    /**
     * Record element interaction (for learning)
     */
    public void recordInteraction(String elementType, String elementText,
                                  String action, boolean success,
                                  String application, long contextHash) {
        asyncExecutor.submit(() -> {
            try {
                String sql = "INSERT INTO element_interactions " +
                        "(timestamp, element_type, element_text, action, success, " +
                        "application, context_hash) VALUES (?, ?, ?, ?, ?, ?, ?)";

                try (PreparedStatement stmt = connection.prepareStatement(sql)) {
                    stmt.setString(1, getCurrentTimestamp());
                    stmt.setString(2, elementType);
                    stmt.setString(3, elementText);
                    stmt.setString(4, action);
                    stmt.setBoolean(5, success);
                    stmt.setString(6, application);
                    stmt.setLong(7, contextHash);

                    stmt.executeUpdate();
                }
            } catch (SQLException e) {
                System.err.println("✗ Failed to record interaction: " + e.getMessage());
            }
        });
    }

    // ========================================================================
    // QUERY OPERATIONS
    // ========================================================================

    /**
     * Get recent tasks
     */
    public List<TaskSummary> getRecentTasks(int limit) throws SQLException {
        List<TaskSummary> tasks = new ArrayList<>();

        String sql = "SELECT id, timestamp, command, objective, " +
                "total_steps, successful_steps, failed_steps, " +
                "duration_ms, completed FROM tasks " +
                "ORDER BY timestamp DESC LIMIT ?";

        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setInt(1, limit);

            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    TaskSummary task = new TaskSummary();
                    task.id = rs.getLong("id");
                    task.timestamp = rs.getString("timestamp");
                    task.command = rs.getString("command");
                    task.objective = rs.getString("objective");
                    task.totalSteps = rs.getInt("total_steps");
                    task.successfulSteps = rs.getInt("successful_steps");
                    task.failedSteps = rs.getInt("failed_steps");
                    task.durationMs = rs.getLong("duration_ms");
                    task.completed = rs.getBoolean("completed");

                    tasks.add(task);
                }
            }
        }

        return tasks;
    }

    /**
     * Get similar past tasks
     */
    public List<TaskSummary> findSimilarTasks(String command, int limit)
            throws SQLException {
        List<TaskSummary> tasks = new ArrayList<>();

        String sql = "SELECT id, timestamp, command, objective, " +
                "total_steps, successful_steps, failed_steps, " +
                "duration_ms, completed FROM tasks " +
                "WHERE command LIKE ? OR objective LIKE ? " +
                "ORDER BY completed DESC, timestamp DESC LIMIT ?";

        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            String pattern = "%" + command + "%";
            stmt.setString(1, pattern);
            stmt.setString(2, pattern);
            stmt.setInt(3, limit);

            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    TaskSummary task = new TaskSummary();
                    task.id = rs.getLong("id");
                    task.timestamp = rs.getString("timestamp");
                    task.command = rs.getString("command");
                    task.objective = rs.getString("objective");
                    task.totalSteps = rs.getInt("total_steps");
                    task.successfulSteps = rs.getInt("successful_steps");
                    task.failedSteps = rs.getInt("failed_steps");
                    task.durationMs = rs.getLong("duration_ms");
                    task.completed = rs.getBoolean("completed");

                    tasks.add(task);
                }
            }
        }

        return tasks;
    }

    /**
     * Get performance statistics
     */
    public PerformanceStats getPerformanceStats() throws SQLException {
        PerformanceStats stats = new PerformanceStats();

        String sql = "SELECT " +
                "COUNT(*) as total_tasks, " +
                "SUM(CASE WHEN completed = 1 THEN 1 ELSE 0 END) as completed_tasks, " +
                "SUM(total_steps) as total_steps, " +
                "SUM(successful_steps) as successful_steps, " +
                "AVG(duration_ms) as avg_duration " +
                "FROM tasks";

        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {

            if (rs.next()) {
                stats.totalTasks = rs.getInt("total_tasks");
                stats.completedTasks = rs.getInt("completed_tasks");
                stats.totalSteps = rs.getInt("total_steps");
                stats.successfulSteps = rs.getInt("successful_steps");
                stats.avgDurationMs = rs.getDouble("avg_duration");
            }
        }

        return stats;
    }

    /**
     * Get most successful actions for a target
     */
    public Map<String, Double> getActionSuccessRates(String elementType)
            throws SQLException {
        Map<String, Double> rates = new HashMap<>();

        String sql = "SELECT action, " +
                "COUNT(*) as total, " +
                "SUM(CASE WHEN success = 1 THEN 1 ELSE 0 END) as successes " +
                "FROM element_interactions " +
                "WHERE element_type = ? " +
                "GROUP BY action";

        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setString(1, elementType);

            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String action = rs.getString("action");
                    int total = rs.getInt("total");
                    int successes = rs.getInt("successes");

                    double rate = total > 0 ? (double) successes / total : 0.0;
                    rates.put(action, rate);
                }
            }
        }

        return rates;
    }

    // ========================================================================
    // MAINTENANCE
    // ========================================================================

    /**
     * Clean old history
     */
    public void cleanOldHistory() throws SQLException {
        String cutoffDate = LocalDateTime.now()
                .minusDays(MAX_HISTORY_DAYS)
                .format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);

        String sql = "DELETE FROM tasks WHERE timestamp < ?";

        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setString(1, cutoffDate);
            int deleted = stmt.executeUpdate();

            System.out.printf("✓ Cleaned %d old task records\n", deleted);
        }
    }

    /**
     * Backup database
     */
    public void backup() throws IOException, SQLException {
        File backupDir = new File(BACKUP_DIR);
        if (!backupDir.exists()) {
            backupDir.mkdirs();
        }

        String timestamp = LocalDateTime.now()
                .format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
        String backupFile = BACKUP_DIR + "/task_history_" + timestamp + ".db";

        // Close and reopen connection
        connection.close();

        Files.copy(
                Paths.get(DB_FILE),
                Paths.get(backupFile),
                StandardCopyOption.REPLACE_EXISTING
        );

        // Reconnect
        connection = DriverManager.getConnection("jdbc:sqlite:" + DB_FILE);

        System.out.println("✓ Database backed up to: " + backupFile);
    }

    private void scheduleAutoBackup() {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        scheduler.scheduleAtFixedRate(() -> {
            try {
                backup();
            } catch (Exception e) {
                System.err.println("✗ Auto-backup failed: " + e.getMessage());
            }
        }, 24, 24, TimeUnit.HOURS);
    }

    /**
     * Vacuum database to optimize performance
     */
    public void vacuum() throws SQLException {
        try (Statement stmt = connection.createStatement()) {
            stmt.execute("VACUUM");
            System.out.println("✓ Database optimized");
        }
    }

    // ========================================================================
    // MODELS
    // ========================================================================

    public static class TaskSummary {
        public long id;
        public String timestamp;
        public String command;
        public String objective;
        public int totalSteps;
        public int successfulSteps;
        public int failedSteps;
        public long durationMs;
        public boolean completed;

        @Override
        public String toString() {
            return String.format("[%d] %s - %s (%s) - %d/%d steps - %.1fs",
                    id, timestamp, objective,
                    completed ? "✓" : "✗",
                    successfulSteps, totalSteps,
                    durationMs / 1000.0);
        }
    }

    public static class PerformanceStats {
        public int totalTasks;
        public int completedTasks;
        public int totalSteps;
        public int successfulSteps;
        public double avgDurationMs;

        @Override
        public String toString() {
            return String.format(
                    "Tasks: %d (%d completed, %.1f%%)\n" +
                            "Steps: %d (%d successful, %.1f%%)\n" +
                            "Avg Duration: %.1fs",
                    totalTasks, completedTasks,
                    totalTasks > 0 ? 100.0 * completedTasks / totalTasks : 0,
                    totalSteps, successfulSteps,
                    totalSteps > 0 ? 100.0 * successfulSteps / totalSteps : 0,
                    avgDurationMs / 1000.0
            );
        }
    }

    // ========================================================================
    // UTILITIES
    // ========================================================================

    private String getCurrentTimestamp() {
        return LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
    }

    public void printStatistics() throws SQLException {
        System.out.println("\n" + "=".repeat(60));
        System.out.println("  DATABASE STATISTICS");
        System.out.println("=".repeat(60));

        PerformanceStats stats = getPerformanceStats();
        System.out.println(stats);

        System.out.println("\nRecent Tasks:");
        List<TaskSummary> recent = getRecentTasks(5);
        for (TaskSummary task : recent) {
            System.out.println("  " + task);
        }

        System.out.println("=".repeat(60));
    }

    public void close() {
        asyncExecutor.shutdown();
        try {
            if (!asyncExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                asyncExecutor.shutdownNow();
            }

            if (connection != null && !connection.isClosed()) {
                connection.close();
                System.out.println("✓ Database connection closed");
            }
        } catch (Exception e) {
            System.err.println("✗ Error closing database: " + e.getMessage());
        }
    }
}