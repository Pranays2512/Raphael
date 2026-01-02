@echo off
REM build_and_compile.bat - Complete build script for AI Agent System
echo ============================================================
echo   AI AGENT SYSTEM - BUILD SCRIPT
echo ============================================================
echo.

REM ============================================================
REM Check prerequisites
REM ============================================================
echo [1/5] Checking prerequisites...
echo.

REM Check Java
java -version >nul 2>&1
if errorlevel 1 (
    echo ERROR: Java not found. Please install JDK 11 or higher.
    exit /b 1
)
echo   ✓ Java found

REM Check C++ compiler
where cl >nul 2>&1
if errorlevel 1 (
    echo ERROR: Visual Studio C++ compiler not found.
    echo Please run this from "Developer Command Prompt for VS"
    exit /b 1
)
echo   ✓ C++ compiler found
echo.

REM ============================================================
REM Create directory structure
REM ============================================================
echo [2/5] Creating directory structure...
echo.

if not exist "bin" mkdir bin
if not exist "lib" mkdir lib
if not exist "build" mkdir build
if not exist "logs" mkdir logs
if not exist "db_backups" mkdir db_backups

echo   ✓ Directories created
echo.

REM ============================================================
REM Download dependencies
REM ============================================================
echo [3/5] Checking dependencies...
echo.

if not exist "lib\gson-2.10.1.jar" (
    echo   Downloading Gson...
    powershell -Command "Invoke-WebRequest -Uri 'https://repo1.maven.org/maven2/com/google/code/gson/gson/2.10.1/gson-2.10.1.jar' -OutFile 'lib\gson-2.10.1.jar'"
)
echo   ✓ Gson available

if not exist "lib\sqlite-jdbc-3.43.0.0.jar" (
    echo   Downloading SQLite JDBC...
    powershell -Command "Invoke-WebRequest -Uri 'https://repo1.maven.org/maven2/org/xerial/sqlite-jdbc/3.43.0.0/sqlite-jdbc-3.43.0.0.jar' -OutFile 'lib\sqlite-jdbc-3.43.0.0.jar'"
)
echo   ✓ SQLite JDBC available
echo.

REM ============================================================
REM Compile C++ components
REM ============================================================
echo [4/5] Compiling C++ components...
echo.

echo   Compiling read_ui_raw.cpp...
cl /EHsc /std:c++17 /O2 ^
    /I"%PROGRAMFILES(X86)%\Windows Kits\10\Include\10.0.19041.0\um" ^
    /I"%PROGRAMFILES(X86)%\Windows Kits\10\Include\10.0.19041.0\shared" ^
    read_ui_raw.cpp ^
    /link ^
    /LIBPATH:"%PROGRAMFILES(X86)%\Windows Kits\10\Lib\10.0.19041.0\um\x64" ^
    ole32.lib uiautomationcore.lib user32.lib oleaut32.lib ^
    /OUT:bin\read_ui_raw.exe

if errorlevel 1 (
    echo ERROR: Failed to compile read_ui_raw.cpp
    exit /b 1
)
echo   ✓ read_ui_raw.exe compiled

echo   Compiling cpp_actions.cpp...
cl /EHsc /std:c++17 /O2 ^
    /I"%PROGRAMFILES(X86)%\Windows Kits\10\Include\10.0.19041.0\um" ^
    /I"%PROGRAMFILES(X86)%\Windows Kits\10\Include\10.0.19041.0\shared" ^
    cpp_actions.cpp ^
    /link ^
    /LIBPATH:"%PROGRAMFILES(X86)%\Windows Kits\10\Lib\10.0.19041.0\um\x64" ^
    ole32.lib uiautomationcore.lib user32.lib oleaut32.lib ^
    /OUT:bin\cpp_actions.exe

if errorlevel 1 (
    echo ERROR: Failed to compile cpp_actions.cpp
    exit /b 1
)
echo   ✓ cpp_actions.exe compiled
echo.

REM Clean up intermediate files
del *.obj 2>nul

REM ============================================================
REM Compile Java components
REM ============================================================
echo [5/5] Compiling Java components...
echo.

REM Set classpath
set CLASSPATH=lib\gson-2.10.1.jar;lib\sqlite-jdbc-3.43.0.0.jar

REM Compile all Java files
echo   Compiling Java sources...
javac -cp %CLASSPATH% -d build ^
    ReadingEngine\coordinates\CoordinateMap.java ^
    ReadingEngine\ai\AIAgent.java ^
    ReadingEngine\actions\ActionExecutor.java ^
    ReadingEngine\database\TaskDatabase.java ^
    ReadingEngine\MainApplication.java

if errorlevel 1 (
    echo ERROR: Failed to compile Java sources
    exit /b 1
)
echo   ✓ Java compiled

REM Create JAR
echo   Creating JAR file...
cd build
jar cvfe ..\bin\ai-agent.jar ReadingEngine.MainApplication ReadingEngine\*.class ReadingEngine\coordinates\*.class ReadingEngine\ai\*.class ReadingEngine\actions\*.class ReadingEngine\database\*.class
cd ..

if errorlevel 1 (
    echo ERROR: Failed to create JAR
    exit /b 1
)
echo   ✓ JAR created
echo.

REM ============================================================
REM Create run script
REM ============================================================
echo Creating run script...
echo @echo off > run.bat
echo REM AI Agent System Runner >> run.bat
echo. >> run.bat
echo if "%%CLAUDE_API_KEY%%"=="" ( >> run.bat
echo     echo ERROR: CLAUDE_API_KEY environment variable not set >> run.bat
echo     echo Please set it with: set CLAUDE_API_KEY=your-key-here >> run.bat
echo     exit /b 1 >> run.bat
echo ) >> run.bat
echo. >> run.bat
echo set CLASSPATH=lib\gson-2.10.1.jar;lib\sqlite-jdbc-3.43.0.0.jar;bin\ai-agent.jar >> run.bat
echo java -cp %%CLASSPATH%% ReadingEngine.MainApplication >> run.bat

echo   ✓ run.bat created
echo.

REM ============================================================
REM Success
REM ============================================================
echo ============================================================
echo   BUILD COMPLETED SUCCESSFULLY!
echo ============================================================
echo.
echo Build artifacts:
echo   • bin\read_ui_raw.exe  - UI Scanner
echo   • bin\cpp_actions.exe  - Action Executor
echo   • bin\ai-agent.jar     - Java Application
echo.
echo To run the application:
echo   1. Set your API key: set key
echo   2. Run: run.bat
echo.
echo ============================================================