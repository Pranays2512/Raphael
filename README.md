# Raphael System - Agentic AI


A complete, AI agent system that uses AI to understand and automate desktop UI interactions.

---

## 🌟 Features

### Core Capabilities
- **Natural Language Control**: Describe tasks in plain English
- **Intelligent Planning**: AI generates multi-step execution plans
- **Visual UI Understanding**: Scans all applications and UI elements
- **Automated Execution**: Performs clicks, typing, selections, and more
- **Learning & Memory**: Learns from past actions for better performance
- **Multi-Application Support**: Works across all Windows applications
- **Task History Database**: Tracks all actions for analytics and replay

### Technical Highlights
-  Production-grade error handling and recovery
-  Hierarchical UI context (active + background apps)
-  60-75% token reduction with schema compression
-  SQLite database for persistent history
-  Async action execution
-  Real-time UI state hashing for change detection
-  Fallback strategies for failed actions

---

## 📋 Requirements

### Software Prerequisites
1. **Windows 10/11** (64-bit)
2. **Java Development Kit (JDK) 11+**
    - Download: https://adoptium.net/
    - Verify: `java -version`

3. **Visual Studio 2019/2022** (for C++ compilation)
    - With "Desktop development with C++" workload
    - Or install "Build Tools for Visual Studio"

4. **API Key**
    - Get yours at: https://ollama.ai/api-keys
    - Free tier available for testing

### System Requirements
- **RAM**: 4GB minimum, 8GB recommended
- **Disk Space**: 500MB for installation + space for database
- **Internet**: Required for Claude API calls

---

## 🚀 Quick Start

### 1. Installation

```batch
# Clone or download the project
cd Raphael

# Run the build script (from Developer Command Prompt)
build_and_compile.bat
```

The build script will:
- Download required Java libraries (Gson, SQLite JDBC)
- Compile C++ UI scanner and action executor
- Compile Java components
- Create executable JAR
- Generate run scripts

### 2. Configuration

Set your API key:

```batch
set API_KEY=your-api-key
```

**For persistent setup**, add to System Environment Variables:
1. Win + R → `sysdm.cpl`
2. Advanced → Environment Variables
3. New User Variable: `API_KEY = your-key-here`

### 3. Run the Application

```batch
run.bat
```

---

## 💡 Usage Examples

### Interactive Mode (Default)

```
> Click the login button
AI will scan UI, find the login button, and click it

> Type "hello@example.com" in the email field
AI will locate email input and type the text

> Fill out the registration form
AI will create a multi-step plan to complete the form

> Open settings and enable dark mode
AI will navigate through menus and toggle the setting
```

### System Commands

```
> scan       - Scan current UI state
> stats      - Show performance statistics
> history    - View task history
> clear      - Clear AI conversation memory
> export     - Export current UI scan to file
> help       - Show all commands
> quit       - Exit application
```

---

## 🏗️ Architecture

### Component Overview

```
┌─────────────────────────────────────────────────────────┐
│                  MainApplication.java                    │
│              (Orchestrates entire system)                │
└───────────────────────┬─────────────────────────────────┘
                        │
        ┌───────────────┼───────────────┐
        │               │               │
        ▼               ▼               ▼
┌──────────────┐ ┌──────────────┐ ┌──────────────┐
│   AIAgent    │ │CoordinateMap │ │ActionExecutor│
│ (Planning)   │ │(UI Scanning) │ │(Execution)   │
└──────┬───────┘ └──────┬───────┘ └──────┬───────┘
       │                │                │
       │                │                │
       ▼                ▼                ▼
┌──────────────┐ ┌──────────────┐ ┌──────────────┐
│    AI API    │ │read_ui_raw   │ │cpp_actions   │
│   (Cloud)    │ │   (.exe)     │ │   (.exe)     │
└──────────────┘ └──────────────┘ └──────┬───────┘
                                         │
                                         ▼
                                  ┌──────────────┐
                                  │TaskDatabase  │
                                  │  (SQLite)    │
                                  └──────────────┘


┌─────────────────────────────────────────────────────────┐
│                     UI (Electron)                        │
└───────────────────────┬─────────────────────────────────┘
                        │
        ┌───────────────┼───────────────┐
        │               │               │
        ▼               ▼               ▼
┌──────────────┐ ┌──────────────┐ ┌──────────────┐
│ index.html   │ │    CSS       │ │ JavaScript   │
│ (Renderer)   │ │ (UI Styles)  │ │ (UI Logic)   │
└──────┬───────┘ └──────┬───────┘ └──────┬───────┘
       │                │                │
       ▼                ▼                ▼
┌──────────────┐ ┌──────────────┐ ┌──────────────┐
│ Electron     │ │ preload.js   │ │  app.js      │
│  main.js     │ │ (IPC Bridge) │ │ api.js       │
└──────┬───────┘ └──────────────┘ └──────────────┘
       │
       ▼
┌─────────────────────────────────────────────────────────┐
│               JavaBridge / IPC Interface                 │
│        (UI ↔ MainApplication.java)                       │
└─────────────────────────────────────────────────────────┘

```

### Data Flow

1. **UI Scanning** (C++ → Java)
    - `read_ui_raw.exe` scans all windows using UI Automation API
    - Sends JSON elements via named pipe
    - Java receives and categorizes elements hierarchically

2. **AI Planning** (Java → Claude → Java)
    - Sends UI context + user command to Claude API
    - Receives structured execution plan
    - Validates and stores plan

3. **Action Execution** (Java → C++ → OS)
    - For each step, finds target element
    - Calls `cpp_actions.exe` with coordinates
    - C++ performs native mouse/keyboard actions

4. **Database Recording** (Async)
    - All tasks, steps, and results saved to SQLite
    - Enables learning and analytics

---

## 📁 Project Structure

```
Raphael/
├── ReadingEngine/
│   ├── MainApplication.java           # Main orchestrator
│   ├── ai/
│   │   └── AIAgent.java               # Claude API integration
│   ├── actions/
│   │   └── ActionExecutor.java        # Action coordination
│   ├── coordinates/
│   │   └── CoordinateMap.java         # UI scanning & parsing
│   └── database/
│       └── TaskDatabase.java          # SQLite database
│
├── read_ui_raw.cpp                    # C++ UI scanner
├── cpp_actions.cpp                    # C++ action executor
│
├── build_and_compile.bat              # Build script
├── run.bat                            # Run script (auto-generated)
├── README.md                          # This file
│
├── bin/                               # Compiled executables
│   ├── read_ui_raw.exe
│   ├── cpp_actions.exe
│   └── ai-agent.jar
│
├── lib/                               # Java dependencies
│   ├── gson-2.10.1.jar
│   └── sqlite-jdbc-3.43.0.0.jar
│
├── build/                             # Compiled Java classes
├── logs/                              # Log files
├── db_backups/                        # Database backups
└── task_history.db                    # SQLite database
```

---

## 🔧 Advanced Configuration

### Modify Application Behavior

Edit `MainApplication.java`:

```java
// Enable continuous monitoring mode
private static final boolean CONTINUOUS_MODE = true;
private static final int SCAN_INTERVAL_MS = 2000;

// Adjust AI parameters
private static final String CLAUDE_MODEL = "claude-sonnet-4-20250514";
private static final int MAX_TOKENS = 4096;
```

### Database Settings

Edit `TaskDatabase.java`:

```java
// Database file location
private static final String DB_FILE = "task_history.db";

// History retention
private static final int MAX_HISTORY_DAYS = 90;

// Enable auto-backup
private static final boolean AUTO_BACKUP = true;
```

### Action Execution Tuning

Edit `ActionExecutor.java`:

```java
// Increase timeout for slow applications
private static final int ACTION_TIMEOUT_MS = 15000;

// Retry failed actions
private static final int MAX_RETRIES = 5;

// Enable verification after each action
private static final boolean ENABLE_VERIFICATION = true;
```

---

## 🛠️ Troubleshooting

### Common Issues

#### "API_KEY not set"
**Solution**: Set environment variable before running:
```batch
set API_KEY=your-key-here
```

#### "Failed to compile C++ components"
**Solution**: Run from "Developer Command Prompt for VS":
```batch
# Find it in Start Menu:
Start → Visual Studio 2022 → Developer Command Prompt
cd path\to\project
build_and_compile.bat
```

#### "Pipe connection failed"
**Solution**:
1. Ensure `read_ui_raw.exe` is in same directory
2. Check Windows Firewall isn't blocking
3. Run as Administrator if needed

#### "Element not found"
**Solution**:
1. Run `scan` command to verify element exists
2. Check element text matches exactly
3. Try more specific descriptions
4. Ensure window is in foreground

#### "SQLite error"
**Solution**:
1. Delete `task_history.db` to reset
2. Check disk space available
3. Ensure no other process has DB locked

---

## 📊 Performance Optimization

### Token Usage Reduction
The system uses schema compression to reduce Claude API costs:
- JSON format: ~10,000 tokens per request
- Schema format: ~3,000 tokens per request (70% reduction)
- Compact format: ~2,500 tokens per request (75% reduction)

### Speed Optimization
1. **Parallel Actions**: Multiple steps can execute concurrently
2. **Smart Caching**: UI context cached between similar operations
3. **Lazy Loading**: Database queries run asynchronously

### Database Maintenance
```batch
# From application:
> stats     # Check database size and performance

# Manual cleanup:
# Delete task_history.db periodically
# Or run vacuum command in application
```

---

## 🔐 Security Considerations

### Action Safety
- All actions confirmed by user (default)
- No file system modification without explicit commands
- Database stores all actions for audit trail
- Rate limiting on API calls

### Data Privacy
- UI snapshots stored locally only
- Claude API receives minimal context
- Database can be encrypted (SQLite PRAGMA)
- No data sent to external services except Claude API

---

## 📈 Analytics & Monitoring

### View Statistics
```batch
> stats
```

Shows:
- Total tasks executed
- Success/failure rates
- Token usage
- Database size
- Performance metrics

### Query History
```sql
-- Connect to task_history.db with SQLite client
sqlite3 task_history.db

-- Recent tasks
SELECT * FROM tasks ORDER BY timestamp DESC LIMIT 10;

-- Success rate by action
SELECT action, 
       COUNT(*) as total, 
       SUM(success) as successes,
       (SUM(success) * 100.0 / COUNT(*)) as success_rate
FROM steps 
GROUP BY action;

-- Performance over time
SELECT DATE(timestamp) as date,
       AVG(duration_ms) as avg_duration,
       COUNT(*) as task_count
FROM tasks 
GROUP BY DATE(timestamp)
ORDER BY date DESC;
```

---

## Contributing

### Development Setup
1. Fork the repository
2. Create feature branch: `git checkout -b feature/amazing-feature`
3. Commit changes: `git commit -m 'Add amazing feature'`
4. Push to branch: `git push origin feature/amazing-feature`
5. Open Pull Request

### Code Style
- **Java**: Google Java Style Guide
- **C++**: Microsoft C++ Coding Conventions
- **Comments**: Detailed javadoc/doxygen for all public methods

---

## 📜 License

This project is provided as-is for educational and commercial use.

**Dependencies:**
- Gson: Apache 2.0 License
- SQLite JDBC: Apache 2.0 License
- Windows UI Automation: Microsoft Platform SDK

---

### Community
- GitHub Issues: Report bugs and request features
- Discussions: Share use cases and get help

---

## ⚡ Quick Reference

### Essential Commands
```batch
# Build
build_and_compile.bat

# Run
run.bat

# Inside application:
> scan                  # Scan UI
> <natural command>     # Execute task
> stats                 # View statistics
> history               # View history
> quit                  # Exit
```

### Files to Backup
- `task_history.db` - All task history
- `db_backups/` - Automatic backups
- Any exported UI scans

### Files to .gitignore
```
task_history.db
db_backups/
logs/
*.obj
*.exe
build/
bin/ai-agent.jar
```

---

**Built with ❤️ for automation enthusiasts**
