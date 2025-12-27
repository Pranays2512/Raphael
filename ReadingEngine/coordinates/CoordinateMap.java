// coordinates/CoordinateMap.java - Production-Grade with Schema-Based Compression
package ReadingEngine.coordinates;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;

import java.io.*;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Production-grade UI Automation Coordinator with Schema-Based Encoding
 * Reduces token usage by 60-75% compared to verbose JSON
 */
public class CoordinateMap {

    // ========================================================================
    // CONFIGURATION
    // ========================================================================
    private static final String PIPE_NAME = "\\\\.\\pipe\\UIAutomationPipe";
    private static final int PIPE_TIMEOUT_MS = 30000;
    private static final int MAX_RETRIES = 3;
    private static final boolean VERBOSE_MODE = true;

    // Schema encoding format options
    private static final String FORMAT_JSON = "json";
    private static final String FORMAT_SCHEMA = "schema";
    private static final String FORMAT_COMPACT = "compact";

    // ========================================================================
    // UI ELEMENT MODEL
    // ========================================================================
    static class UIElement {
        String type;
        String text;
        int x, y, w, h;
        boolean enabled;
        boolean focused;
        String value;
        Boolean checked;
        Boolean selected;

        transient int centerX;
        transient int centerY;
        transient int area;
        transient String category;

        void calculateDerivedFields() {
            this.centerX = x + (w / 2);
            this.centerY = y + (h / 2);
            this.area = w * h;
            this.category = determineCategory();
        }

        boolean isActionable() {
            if (!enabled) return false;
            return type.equals("Button") || type.equals("Link") || type.equals("Input") ||
                    type.equals("Checkbox") || type.equals("Radio") || type.equals("Dropdown") ||
                    type.equals("MenuItem") || type.equals("Tab");
        }

        boolean isInformational() {
            if (type.equals("Label") || type.equals("Text")) {
                return text != null && !text.trim().isEmpty();
            }
            if (type.equals("Document")) {
                return text != null && !text.trim().isEmpty();
            }
            return type.equals("StatusBar") || type.equals("ToolTip");
        }

        boolean isStructural() {
            if (type.equals("Window") || type.equals("Dialog")) return true;
            if (type.equals("Group") || type.equals("Pane")) {
                return text != null && !text.trim().isEmpty();
            }
            return false;
        }

        boolean isNoise() {
            if ((type.equals("Pane") || type.equals("Group")) &&
                    (text == null || text.trim().isEmpty())) return true;
            return type.equals("Image") || type.equals("Scroll") || type.equals("Separator");
        }

        boolean shouldInclude() {
            return isActionable() || isInformational() || isStructural();
        }

        String determineCategory() {
            if (isActionable()) return "actionable";
            if (isInformational()) return "informational";
            if (isStructural()) return "structural";
            return "noise";
        }

        boolean hasValidGeometry() {
            return w > 0 && h > 0 && x >= 0 && y >= 0;
        }

        String getDisplayText() {
            StringBuilder sb = new StringBuilder();
            sb.append(text != null && !text.isEmpty() ? text : "<no text>");
            if (value != null && !value.isEmpty() && !value.equals(text)) {
                sb.append(" [Val: ").append(value).append("]");
            }
            if (checked != null && checked) sb.append(" [CHECKED]");
            if (selected != null && selected) sb.append(" [SELECTED]");
            if (focused) sb.append(" [FOCUSED]");
            return sb.toString();
        }

        @Override
        public String toString() {
            return String.format("[%-12s] %-10s %-40s @ (%4d,%4d) %4dx%-4d %s",
                    type, "[" + category + "]", truncate(getDisplayText(), 40),
                    x, y, w, h, enabled ? "✓" : "✗");
        }

        private static String truncate(String str, int maxLen) {
            if (str == null) return "";
            return str.length() <= maxLen ? str : str.substring(0, maxLen - 3) + "...";
        }
    }

    // ========================================================================
    // SCAN METADATA
    // ========================================================================
    static class ScanMetadata {
        long hash;
        int totalElements;
        long scanTimeMs;
        String timestamp;

        ScanMetadata() {
            this.timestamp = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss")
                    .format(new java.util.Date());
        }

        @Override
        public String toString() {
            return String.format("Hash: %d | Elements: %d | Time: %dms | Timestamp: %s",
                    hash, totalElements, scanTimeMs, timestamp);
        }
    }

    // ========================================================================
    // APPLICATION CONTEXT MODEL WITH HIERARCHICAL GROUPING
    // ========================================================================
    static class ApplicationContext {
        String activeWindow;
        String activeApplication;
        List<String> openWindows = new ArrayList<>();
        List<String> browserTabs = new ArrayList<>();
        String focusedTab;
        Map<String, String> additionalContext = new HashMap<>();

        // Hierarchical grouping - ALL apps and windows
        Map<String, WindowGroup> windowGroups = new LinkedHashMap<>();
        String focusedWindowKey;

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder();
            sb.append("Active: ").append(activeApplication);
            if (!browserTabs.isEmpty()) {
                sb.append(" (").append(browserTabs.size()).append(" tabs)");
            }
            return sb.toString();
        }
    }

    /**
     * Represents a window or tab with its UI elements
     */
    static class WindowGroup {
        String title;
        String type; // "window", "tab", "dialog"
        boolean isFocused;
        List<UIElement> actionableElements = new ArrayList<>();
        List<UIElement> informationalElements = new ArrayList<>();
        List<UIElement> structuralElements = new ArrayList<>();

        int getTotalElements() {
            return actionableElements.size() + informationalElements.size() + structuralElements.size();
        }

        @Override
        public String toString() {
            return String.format("%s (%d elements)%s",
                    title, getTotalElements(), isFocused ? " [FOCUSED]" : "");
        }
    }

    // ========================================================================
    // STATE
    // ========================================================================
    private final List<UIElement> allElements = Collections.synchronizedList(new ArrayList<>());
    private final List<UIElement> actionableElements = Collections.synchronizedList(new ArrayList<>());
    private final List<UIElement> informationalElements = Collections.synchronizedList(new ArrayList<>());
    private final List<UIElement> structuralElements = Collections.synchronizedList(new ArrayList<>());
    private final List<UIElement> contextElements = Collections.synchronizedList(new ArrayList<>());

    private ScanMetadata metadata = null;
    private ApplicationContext appContext = new ApplicationContext();
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    private final Gson compactGson = new Gson();

    private int invalidElementsSkipped = 0;
    private int noiseElementsFiltered = 0;
    private int parseErrors = 0;

    // ========================================================================
    // APPLICATION CONTEXT EXTRACTION WITH HIERARCHICAL GROUPING
    // ========================================================================

    /**
     * Extract application context and group elements hierarchically
     * Groups ALL windows and tabs, not just the active one
     */
    private void extractApplicationContext() {
        System.out.println("\n→ Extracting application context and grouping elements...");

        // Step 1: Identify ALL windows and tabs
        identifyAllWindowsAndTabs();

        // Step 2: Group elements by their parent window/tab
        groupElementsByHierarchy();

        // Step 3: Detect specific application contexts
        detectSpecificContexts();

        System.out.println("✓ Context extracted: " + appContext);
        System.out.printf("✓ Grouped into %d window/tab groups\n", appContext.windowGroups.size());
    }

    /**
     * Identify ALL windows and tabs in the UI (both active and background)
     */
    private void identifyAllWindowsAndTabs() {
        // Find ALL windows (not just focused)
        for (UIElement elem : structuralElements) {
            if (elem.type.equals("Window")) {
                String windowKey = "win_" + elem.text + "_" + elem.x + "_" + elem.y;
                WindowGroup group = new WindowGroup();
                group.title = elem.text != null ? elem.text : "Untitled Window";
                group.type = "window";
                group.isFocused = elem.focused;

                appContext.windowGroups.put(windowKey, group);
                appContext.openWindows.add(group.title);

                if (group.isFocused) {
                    appContext.activeWindow = group.title;
                    appContext.activeApplication = extractApplicationName(group.title);
                    appContext.focusedWindowKey = windowKey;
                }
            }
        }

        // If no focused window, take the first one
        if (appContext.activeWindow == null && !appContext.windowGroups.isEmpty()) {
            WindowGroup firstGroup = appContext.windowGroups.values().iterator().next();
            appContext.activeWindow = firstGroup.title;
            appContext.activeApplication = extractApplicationName(firstGroup.title);
            appContext.focusedWindowKey = appContext.windowGroups.keySet().iterator().next();
            firstGroup.isFocused = true;
        }

        // Find ALL tabs (browser tabs, document tabs, etc.)
        for (UIElement elem : contextElements) {
            if (elem.type.equals("Tab") || elem.type.equals("TabItem")) {
                String tabKey = "tab_" + (elem.text != null ? elem.text : "Untitled") + "_" + elem.x + "_" + elem.y;
                WindowGroup group = new WindowGroup();
                group.title = elem.text != null ? elem.text : "Untitled Tab";
                group.type = "tab";
                group.isFocused = (elem.selected != null && elem.selected) || elem.focused;

                appContext.windowGroups.put(tabKey, group);
                appContext.browserTabs.add(group.title);

                if (group.isFocused) {
                    appContext.focusedTab = group.title;
                }
            }
        }
    }

    /**
     * Group UI elements by their parent window or tab
     * Assigns elements to ALL windows, not just the active one
     */
    private void groupElementsByHierarchy() {
        // Get all window elements for spatial mapping
        Map<String, UIElement> windowElements = new LinkedHashMap<>();
        for (UIElement elem : structuralElements) {
            if (elem.type.equals("Window")) {
                String windowKey = "win_" + elem.text + "_" + elem.x + "_" + elem.y;
                windowElements.put(windowKey, elem);
            }
        }

        // Get all tab elements for spatial mapping
        Map<String, UIElement> tabElements = new LinkedHashMap<>();
        for (UIElement elem : contextElements) {
            if (elem.type.equals("Tab") || elem.type.equals("TabItem")) {
                String tabKey = "tab_" + (elem.text != null ? elem.text : "Untitled") + "_" + elem.x + "_" + elem.y;
                tabElements.put(tabKey, elem);
            }
        }

        // Assign each element to its parent window/tab
        for (UIElement elem : actionableElements) {
            String parentKey = findParentWindowOrTab(elem, windowElements, tabElements);
            WindowGroup group = appContext.windowGroups.get(parentKey);
            if (group != null) {
                group.actionableElements.add(elem);
            }
        }

        for (UIElement elem : informationalElements) {
            String parentKey = findParentWindowOrTab(elem, windowElements, tabElements);
            WindowGroup group = appContext.windowGroups.get(parentKey);
            if (group != null) {
                group.informationalElements.add(elem);
            }
        }

        for (UIElement elem : structuralElements) {
            if (!elem.type.equals("Tab") && !elem.type.equals("TabItem") && !elem.type.equals("Window")) {
                String parentKey = findParentWindowOrTab(elem, windowElements, tabElements);
                WindowGroup group = appContext.windowGroups.get(parentKey);
                if (group != null) {
                    group.structuralElements.add(elem);
                }
            }
        }
    }

    /**
     * Find the parent window or tab for an element based on spatial containment
     */
    private String findParentWindowOrTab(UIElement element,
                                         Map<String, UIElement> windowElements,
                                         Map<String, UIElement> tabElements) {
        // First try to find containing tab (more specific)
        String bestTabKey = findContainingParent(element, tabElements);
        if (bestTabKey != null) {
            return bestTabKey;
        }

        // Then try to find containing window
        String bestWindowKey = findContainingParent(element, windowElements);
        if (bestWindowKey != null) {
            return bestWindowKey;
        }

        // Fallback to focused window/tab
        return appContext.focusedWindowKey;
    }

    /**
     * Find which parent element contains this element spatially
     */
    private String findContainingParent(UIElement element, Map<String, UIElement> parentElements) {
        String bestKey = null;
        int smallestArea = Integer.MAX_VALUE;

        for (Map.Entry<String, UIElement> entry : parentElements.entrySet()) {
            UIElement parent = entry.getValue();

            // Check if element is contained within parent bounds
            if (element.x >= parent.x &&
                    element.y >= parent.y &&
                    element.x + element.w <= parent.x + parent.w &&
                    element.y + element.h <= parent.y + parent.h) {

                // Prefer the smallest containing parent (most specific)
                int parentArea = parent.w * parent.h;
                if (parentArea < smallestArea) {
                    smallestArea = parentArea;
                    bestKey = entry.getKey();
                }
            }
        }

        return bestKey;
    }

    private String extractApplicationName(String windowTitle) {
        if (windowTitle == null) return "Unknown";

        // Common patterns
        if (windowTitle.contains("Chrome") || windowTitle.contains("Google Chrome")) {
            return "Google Chrome";
        } else if (windowTitle.contains("Firefox")) {
            return "Mozilla Firefox";
        } else if (windowTitle.contains("Edge")) {
            return "Microsoft Edge";
        } else if (windowTitle.contains("Notepad")) {
            return "Notepad";
        } else if (windowTitle.contains("Visual Studio Code")) {
            return "VS Code";
        } else if (windowTitle.contains("Excel")) {
            return "Microsoft Excel";
        } else if (windowTitle.contains("Word")) {
            return "Microsoft Word";
        } else if (windowTitle.contains("PowerPoint")) {
            return "Microsoft PowerPoint";
        } else if (windowTitle.contains("Outlook")) {
            return "Microsoft Outlook";
        }

        // Extract from window title (usually "Title - Application")
        String[] parts = windowTitle.split(" - ");
        if (parts.length > 1) {
            return parts[parts.length - 1].trim();
        }

        return windowTitle;
    }

    private void detectSpecificContexts() {
        if (appContext.activeApplication == null) {
            return;
        }

        String app = appContext.activeApplication.toLowerCase();

        if (app.contains("chrome") || app.contains("firefox") || app.contains("edge")) {
            appContext.additionalContext.put("app_type", "browser");
            appContext.additionalContext.put("tab_count", String.valueOf(appContext.browserTabs.size()));
            if (appContext.focusedTab != null) {
                appContext.additionalContext.put("active_tab", appContext.focusedTab);
            }
        }

        if (app.contains("excel") || app.contains("word") || app.contains("powerpoint")) {
            appContext.additionalContext.put("app_type", "office");
        }

        if (app.contains("visual studio") || app.contains("vscode") || app.contains("intellij")) {
            appContext.additionalContext.put("app_type", "ide");
        }
    }

    /**
     * Generate natural language context summary
     */
    private String generateContextSummary() {
        StringBuilder summary = new StringBuilder();

        if (appContext.activeApplication != null && !appContext.activeApplication.isEmpty()) {
            summary.append(appContext.activeApplication).append(" is currently active");

            String appType = appContext.additionalContext.get("app_type");
            if (appType != null) {
                if (appType.equals("browser") && !appContext.browserTabs.isEmpty()) {
                    summary.append(" with ").append(appContext.browserTabs.size()).append(" tab");
                    if (appContext.browserTabs.size() > 1) summary.append("s");

                    if (appContext.focusedTab != null) {
                        summary.append(". Currently viewing: ").append(appContext.focusedTab);
                    }
                }
            }
        }

        if (appContext.openWindows.size() > 1) {
            summary.append(". ").append(appContext.openWindows.size()).append(" applications open in total");
        }

        return summary.toString();
    }

    /**
     * SCHEMA FORMAT - Hierarchical structure showing ALL apps/windows/tabs
     */
    private String encodeSchemaFormat(String userIntent) {
        StringBuilder sb = new StringBuilder();

        // Header
        sb.append("# UI AUTOMATION SCHEMA v2.0 - HIERARCHICAL\n");
        sb.append("# TIMESTAMP: ").append(metadata != null ? metadata.timestamp : "N/A").append("\n");
        sb.append("# HASH: ").append(metadata != null ? metadata.hash : 0).append("\n");
        sb.append("\n");

        // USER INTENT
        sb.append("## USER INTENT\n");
        sb.append("# COMMAND: ").append(userIntent).append("\n");
        sb.append("\n");

        // GLOBAL CONTEXT
        sb.append("## GLOBAL CONTEXT\n");
        sb.append("# ACTIVE_APP: ").append(appContext.activeApplication != null ? appContext.activeApplication : "Unknown").append("\n");
        sb.append("# TOTAL_APPS: ").append(appContext.windowGroups.size()).append("\n");
        sb.append("# CONTEXT_SUMMARY: ").append(generateContextSummary()).append("\n");
        sb.append("\n");

        // Schema definition
        sb.append("## SCHEMA\n");
        sb.append("# ID|CAT|TYPE|TEXT|POS|SIZE|FLAGS\n");
        sb.append("# CAT: A=actionable, I=informational, S=structural\n");
        sb.append("# TYPE: BTN=Button, INP=Input, LBL=Label, LNK=Link, CHK=Checkbox, etc.\n");
        sb.append("# POS: x,y (coordinates)\n");
        sb.append("# SIZE: wxh (dimensions)\n");
        sb.append("# FLAGS: E=enabled, D=disabled, F=focused, C=checked, S=selected\n");
        sb.append("\n");

        // HIERARCHICAL DATA - ALL APPLICATIONS
        sb.append("## HIERARCHICAL DATA - ALL APPLICATIONS\n");
        sb.append("\n");

        int globalElementId = 1;

        // Sort to put focused window/tab first
        List<Map.Entry<String, WindowGroup>> sortedGroups = new ArrayList<>(appContext.windowGroups.entrySet());
        sortedGroups.sort((a, b) -> {
            if (a.getValue().isFocused) return -1;
            if (b.getValue().isFocused) return 1;
            return 0;
        });

        for (Map.Entry<String, WindowGroup> entry : sortedGroups) {
            WindowGroup group = entry.getValue();

            // Application/Window/Tab header
            sb.append("### ");
            if (group.type.equals("window")) {
                sb.append("[WINDOW] ");
            } else if (group.type.equals("tab")) {
                sb.append("[TAB] ");
            }
            sb.append(group.title);
            if (group.isFocused) {
                sb.append(" ★ ACTIVE ★");
            } else {
                sb.append(" (Background)");
            }
            sb.append("\n");

            String appName = extractApplicationName(group.title);
            sb.append("# APPLICATION: ").append(appName).append("\n");
            sb.append("# ELEMENT_COUNT: ").append(group.getTotalElements()).append("\n");
            sb.append("# - Actionable: ").append(group.actionableElements.size()).append("\n");
            sb.append("# - Informational: ").append(group.informationalElements.size()).append("\n");
            sb.append("# - Structural: ").append(group.structuralElements.size()).append("\n");
            sb.append("\n");

            // Actionable elements for this window/tab
            if (!group.actionableElements.isEmpty()) {
                sb.append("## ACTIONABLE ELEMENTS\n");
                for (UIElement e : group.actionableElements) {
                    sb.append(globalElementId++).append("|");
                    sb.append("A|");
                    sb.append(abbreviateType(e.type)).append("|");
                    sb.append(e.text != null ? e.text.replace("|", "¦") : "").append("|");
                    sb.append(e.x).append(",").append(e.y).append("|");
                    sb.append(e.w).append("x").append(e.h).append("|");
                    sb.append(formatFlags(e)).append("\n");
                }
                sb.append("\n");
            }

            // Informational elements for this window/tab
            if (!group.informationalElements.isEmpty()) {
                sb.append("## INFORMATIONAL ELEMENTS\n");
                for (UIElement e : group.informationalElements) {
                    sb.append(globalElementId++).append("|");
                    sb.append("I|");
                    sb.append(abbreviateType(e.type)).append("|");
                    sb.append(e.text != null ? e.text.replace("|", "¦") : "").append("|");
                    sb.append(e.x).append(",").append(e.y).append("|");
                    sb.append(e.w).append("x").append(e.h).append("|");
                    sb.append(formatFlags(e)).append("\n");
                }
                sb.append("\n");
            }

            // Structural elements for this window/tab
            if (!group.structuralElements.isEmpty()) {
                sb.append("## STRUCTURAL ELEMENTS\n");
                for (UIElement e : group.structuralElements) {
                    sb.append(globalElementId++).append("|");
                    sb.append("S|");
                    sb.append(abbreviateType(e.type)).append("|");
                    sb.append(e.text != null ? e.text.replace("|", "¦") : "").append("|");
                    sb.append(e.x).append(",").append(e.y).append("|");
                    sb.append(e.w).append("x").append(e.h).append("|");
                    sb.append(formatFlags(e)).append("\n");
                }
                sb.append("\n");
            }

            sb.append("---\n\n");
        }

        return sb.toString();
    }

    private String formatFlags(UIElement e) {
        StringBuilder flags = new StringBuilder();
        flags.append(e.enabled ? "E" : "D");
        if (e.focused) flags.append("F");
        if (e.checked != null) flags.append(e.checked ? "C" : "U");
        if (e.selected != null && e.selected) flags.append("S");
        if (e.value != null && !e.value.isEmpty()) {
            flags.append("V:").append(e.value.replace("|", "¦"));
        }
        return flags.toString();
    }

    /**
     * COMPACT FORMAT - Hierarchical with aggressive compression
     */
    private String encodeCompactFormat(String userIntent) {
        StringBuilder sb = new StringBuilder();

        sb.append("CMD:").append(userIntent).append("\n");
        sb.append("APPS:").append(appContext.windowGroups.size()).append("\n");
        sb.append("SCH:ID:CAT:TYPE:TEXT:POS:SIZE:FLG\n");
        sb.append("---\n");

        int globalElementId = 1;

        // Sort to put focused first
        List<Map.Entry<String, WindowGroup>> sortedGroups = new ArrayList<>(appContext.windowGroups.entrySet());
        sortedGroups.sort((a, b) -> {
            if (a.getValue().isFocused) return -1;
            if (b.getValue().isFocused) return 1;
            return 0;
        });

        for (Map.Entry<String, WindowGroup> entry : sortedGroups) {
            WindowGroup group = entry.getValue();

            sb.append("APP:").append(group.title).append(group.isFocused ? ":ACTIVE" : ":BG").append("\n");

            for (UIElement e : group.actionableElements) {
                sb.append(globalElementId++).append(":A:");
                sb.append(abbreviateType(e.type)).append(":");
                sb.append(e.text != null ? e.text.replace(":", ";") : "").append(":");
                sb.append(e.x).append(",").append(e.y).append(":");
                sb.append(e.w).append("x").append(e.h).append(":");
                sb.append(e.enabled ? "E" : "D");
                if (e.focused) sb.append("F");
                sb.append("\n");
            }

            for (UIElement e : group.informationalElements) {
                sb.append(globalElementId++).append(":I:");
                sb.append(abbreviateType(e.type)).append(":");
                sb.append(e.text != null ? e.text.replace(":", ";") : "").append(":");
                sb.append(e.x).append(",").append(e.y).append(":");
                sb.append(e.w).append("x").append(e.h).append(":");
                sb.append(e.enabled ? "E" : "D");
                sb.append("\n");
            }

            sb.append("---\n");
        }

        return sb.toString();
    }

    private String abbreviateType(String type) {
        switch (type) {
            case "Button": return "BTN";
            case "Input": return "INP";
            case "Label": return "LBL";
            case "Link": return "LNK";
            case "Checkbox": return "CHK";
            case "Radio": return "RAD";
            case "Dropdown": return "DRP";
            case "Text": return "TXT";
            case "Window": return "WIN";
            case "Dialog": return "DLG";
            case "Group": return "GRP";
            case "MenuItem": return "MNU";
            case "Tab": return "TAB";
            case "Document": return "DOC";
            case "Pane": return "PAN";
            default: return "ELM";
        }
    }

    private String encodeJsonFormat(String userIntent) {
        Map<String, Object> aiPackage = new LinkedHashMap<>();

        aiPackage.put("user_command", userIntent);

        // GLOBAL CONTEXT
        Map<String, Object> globalContext = new LinkedHashMap<>();
        globalContext.put("active_application", appContext.activeApplication);
        globalContext.put("total_applications", appContext.windowGroups.size());
        globalContext.put("context_summary", generateContextSummary());
        aiPackage.put("global_context", globalContext);

        // ALL APPLICATIONS - HIERARCHICAL
        List<Map<String, Object>> applications = new ArrayList<>();

        for (Map.Entry<String, WindowGroup> entry : appContext.windowGroups.entrySet()) {
            WindowGroup group = entry.getValue();

            Map<String, Object> appData = new LinkedHashMap<>();
            appData.put("title", group.title);
            appData.put("type", group.type);
            appData.put("is_active", group.isFocused);
            appData.put("application_name", extractApplicationName(group.title));

            // Elements for this app/window/tab
            List<Map<String, Object>> actionable = new ArrayList<>();
            for (UIElement elem : group.actionableElements) {
                actionable.add(elementToMap(elem));
            }
            appData.put("actionable_elements", actionable);

            List<Map<String, Object>> informational = new ArrayList<>();
            for (UIElement elem : group.informationalElements) {
                informational.add(elementToMap(elem));
            }
            appData.put("informational_elements", informational);

            List<Map<String, Object>> structural = new ArrayList<>();
            for (UIElement elem : group.structuralElements) {
                structural.add(elementToMap(elem));
            }
            appData.put("structural_elements", structural);

            applications.add(appData);
        }

        aiPackage.put("applications", applications);

        if (metadata != null) {
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("screen_hash", metadata.hash);
            meta.put("total_elements_scanned", metadata.totalElements);
            meta.put("scan_time_ms", metadata.scanTimeMs);
            meta.put("timestamp", metadata.timestamp);
            aiPackage.put("metadata", meta);
        }

        aiPackage.put("instructions",
                "All applications, windows, and tabs are listed here hierarchically. " +
                        "The active application is marked with 'is_active: true'. " +
                        "Background applications are also included. " +
                        "Each application contains its own actionable, informational, and structural elements.");

        return gson.toJson(aiPackage);
    }

    private Map<String, Object> elementToMap(UIElement elem) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("type", elem.type);
        map.put("text", elem.text);
        map.put("position", Map.of("x", elem.x, "y", elem.y));
        map.put("size", Map.of("width", elem.w, "height", elem.h));
        map.put("enabled", elem.enabled);
        if (elem.focused) map.put("focused", true);
        if (elem.value != null) map.put("value", elem.value);
        if (elem.checked != null) map.put("checked", elem.checked);
        if (elem.selected != null) map.put("selected", elem.selected);
        return map;
    }

    // ========================================================================
    // PIPE READING
    // ========================================================================
    public boolean readFromPipe() {
        System.out.println("\n" + "=".repeat(60));
        System.out.println("  PHASE 1: CONNECTING TO C++ DATA STREAM");
        System.out.println("=".repeat(60));

        int retryCount = 0;
        while (retryCount < MAX_RETRIES) {
            try {
                if (retryCount > 0) {
                    System.out.printf("Retry attempt %d/%d...\n", retryCount + 1, MAX_RETRIES);
                    Thread.sleep(1000);
                }
                return readFromPipeInternal();
            } catch (FileNotFoundException e) {
                System.err.printf("⚠ Pipe not found (attempt %d/%d). Is C++ executable running?\n",
                        retryCount + 1, MAX_RETRIES);
                retryCount++;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                System.err.println("✗ Thread interrupted during retry delay");
                return false;
            } catch (Exception e) {
                System.err.printf("✗ Unexpected error: %s\n", e.getMessage());
                if (VERBOSE_MODE) e.printStackTrace();
                return false;
            }
        }
        System.err.println("✗ Failed to connect after " + MAX_RETRIES + " attempts");
        return false;
    }

    private boolean readFromPipeInternal() throws IOException {
        System.out.println("→ Connecting to: " + PIPE_NAME);
        long startTime = System.currentTimeMillis();

        try (RandomAccessFile pipe = new RandomAccessFile(PIPE_NAME, "r")) {
            System.out.println("✓ Connected successfully!");
            System.out.println("→ Reading UI element stream...\n");

            String line;
            int count = 0;
            int progressDots = 0;

            while ((line = pipe.readLine()) != null) {
                if (System.currentTimeMillis() - startTime > PIPE_TIMEOUT_MS) {
                    System.err.println("\n✗ Timeout: No data received for " + PIPE_TIMEOUT_MS + "ms");
                    return false;
                }

                try {
                    JsonObject json = compactGson.fromJson(line, JsonObject.class);

                    if (json.has("__END__")) {
                        handleEndMarker(json);
                        break;
                    }

                    UIElement elem = compactGson.fromJson(line, UIElement.class);

                    if (!elem.hasValidGeometry()) {
                        invalidElementsSkipped++;
                        continue;
                    }

                    elem.calculateDerivedFields();
                    allElements.add(elem);

                    if (elem.isActionable()) {
                        actionableElements.add(elem);
                        contextElements.add(elem);
                    } else if (elem.isInformational()) {
                        informationalElements.add(elem);
                        contextElements.add(elem);
                    } else if (elem.isStructural()) {
                        structuralElements.add(elem);
                        contextElements.add(elem);
                    } else {
                        noiseElementsFiltered++;
                    }

                    count++;

                    if (VERBOSE_MODE && count % 50 == 0) {
                        System.out.print(".");
                        progressDots++;
                        if (progressDots % 50 == 0) {
                            System.out.printf(" [%d]\n", count);
                        }
                    }

                } catch (JsonSyntaxException e) {
                    parseErrors++;
                    if (VERBOSE_MODE) {
                        System.err.printf("\n⚠ JSON parse error at element %d: %s\n", count, e.getMessage());
                    }
                }
            }

            if (progressDots > 0) System.out.println();
            printReadStatistics();

            // Extract application context after reading all elements
            extractApplicationContext();

            return true;
        }
    }

    private void handleEndMarker(JsonObject json) {
        metadata = new ScanMetadata();
        metadata.hash = json.get("hash").getAsLong();
        metadata.totalElements = json.get("totalElements").getAsInt();
        metadata.scanTimeMs = json.get("scanTime").getAsLong();

        System.out.println("\n" + "=".repeat(60));
        System.out.println("  C++ SCAN COMPLETE");
        System.out.println("=".repeat(60));
        System.out.println(metadata);
        System.out.println("=".repeat(60));
    }

    private void printReadStatistics() {
        System.out.println("\n" + "=".repeat(60));
        System.out.println("  PHASE 1 COMPLETE: DATA RECEIVED & CATEGORIZED");
        System.out.println("=".repeat(60));
        System.out.printf("✓ Total Elements Received:  %d\n", allElements.size());
        System.out.printf("  ├─ Actionable:             %d\n", actionableElements.size());
        System.out.printf("  ├─ Informational:          %d\n", informationalElements.size());
        System.out.printf("  ├─ Structural:             %d\n", structuralElements.size());
        System.out.printf("  └─ Noise (filtered):       %d\n", noiseElementsFiltered);
        System.out.printf("✓ Context Elements for AI:  %d\n", contextElements.size());
        System.out.printf("⚠ Invalid Skipped:          %d\n", invalidElementsSkipped);
        System.out.printf("⚠ Parse Errors:             %d\n", parseErrors);

        double reductionPercent = 100.0 * noiseElementsFiltered / Math.max(1, allElements.size());
        System.out.printf("📊 Noise Reduction:         %.1f%%\n", reductionPercent);
        System.out.println("=".repeat(60));
    }

    // ========================================================================
    // PHASE 2 & 3: DISPLAY
    // ========================================================================
    public void printReceivedData() {
        System.out.println("\n" + "=".repeat(60));
        System.out.println("  PHASE 2: RAW RECEIVED DATA (SAMPLE)");
        System.out.println("=".repeat(60));

        if (allElements.isEmpty()) {
            System.out.println("⚠ No elements received from C++");
            return;
        }

        System.out.printf("\nShowing first 20 of %d total elements:\n\n", allElements.size());

        int displayCount = Math.min(20, allElements.size());
        for (int i = 0; i < displayCount; i++) {
            System.out.printf("%3d. %s\n", i + 1, allElements.get(i));
        }

        if (allElements.size() > 20) {
            System.out.printf("\n... and %d more elements\n", allElements.size() - 20);
        }
    }

    public void printCategorizedElements() {
        System.out.println("\n" + "=".repeat(60));
        System.out.println("  PHASE 3: HIERARCHICAL GROUPING - ALL APPLICATIONS");
        System.out.println("=".repeat(60));

        System.out.println("\n┌─ APPLICATION HIERARCHY");
        System.out.println("└" + "─".repeat(58));
        System.out.printf("  Total Applications/Windows: %d\n", appContext.windowGroups.size());
        System.out.printf("  Active Application: %s\n\n", appContext.activeApplication);

        // Display each application/window/tab group
        int groupNum = 1;
        for (Map.Entry<String, WindowGroup> entry : appContext.windowGroups.entrySet()) {
            WindowGroup group = entry.getValue();

            System.out.printf("  [%d] %s %s%s\n",
                    groupNum++,
                    group.type.equals("window") ? "🪟" : "📑",
                    group.title,
                    group.isFocused ? " ★ ACTIVE ★" : " (Background)");

            System.out.printf("      Application: %s\n", extractApplicationName(group.title));
            System.out.printf("      └─ Actionable: %d | Informational: %d | Structural: %d\n",
                    group.actionableElements.size(),
                    group.informationalElements.size(),
                    group.structuralElements.size());
            System.out.println();
        }

        System.out.println("=".repeat(60));
        System.out.println("  GLOBAL SUMMARY");
        System.out.println("=".repeat(60));
        System.out.printf("✓ Total Applications:  %d\n", appContext.windowGroups.size());
        System.out.printf("✓ Total Elements:      %d\n", contextElements.size());
        System.out.printf("🗑 Noise Filtered:     %d\n", noiseElementsFiltered);
        System.out.println("=".repeat(60));
    }

    // ========================================================================
    // PHASE 4: ENCODE & COMPARE FORMATS
    // ========================================================================
    public void compareFormats(String userIntent) {
        System.out.println("\n" + "=".repeat(60));
        System.out.println("  PHASE 4: ENCODING COMPARISON");
        System.out.println("=".repeat(60));

        String jsonOutput = encodeJsonFormat(userIntent);
        String schemaOutput = encodeSchemaFormat(userIntent);
        String compactOutput = encodeCompactFormat(userIntent);

        System.out.println("\n📊 FORMAT COMPARISON:");
        System.out.println("─".repeat(60));
        System.out.printf("%-15s %10s  %10s  %8s\n", "Format", "Size", "Estimate", "Reduction");
        System.out.println("─".repeat(60));

        int jsonSize = jsonOutput.length();
        int schemaSize = schemaOutput.length();
        int compactSize = compactOutput.length();

        int jsonTokens = jsonSize / 4;
        int schemaTokens = schemaSize / 4;
        int compactTokens = compactSize / 4;

        System.out.printf("%-15s %10d  ~%8d  %8s\n", "JSON", jsonSize, jsonTokens, "baseline");
        System.out.printf("%-15s %10d  ~%8d  %7.1f%%\n", "SCHEMA", schemaSize, schemaTokens,
                100.0 * (jsonSize - schemaSize) / jsonSize);
        System.out.printf("%-15s %10d  ~%8d  %7.1f%%\n", "COMPACT", compactSize, compactTokens,
                100.0 * (jsonSize - compactSize) / jsonSize);
        System.out.println("─".repeat(60));

        System.out.println("\n💡 RECOMMENDATION:");
        System.out.println("  SCHEMA format provides hierarchical structure for ALL apps");
        System.out.println("  AI can understand: active app, background apps, and their elements");
    }

    public void printFormat(String format, String userIntent) {
        System.out.println("\n" + "=".repeat(60));
        System.out.println("  FINAL PACKAGE - " + format.toUpperCase() + " FORMAT");
        System.out.println("=".repeat(60));

        String output;
        switch (format.toLowerCase()) {
            case FORMAT_SCHEMA:
                output = encodeSchemaFormat(userIntent);
                break;
            case FORMAT_COMPACT:
                output = encodeCompactFormat(userIntent);
                break;
            case FORMAT_JSON:
            default:
                output = encodeJsonFormat(userIntent);
                break;
        }

        System.out.println(output);

        System.out.println("\n" + "=".repeat(60));
        System.out.println("  PACKAGE STATISTICS");
        System.out.println("=".repeat(60));
        System.out.printf("✓ Format:            %s\n", format.toUpperCase());
        System.out.printf("✓ Total Size:        %,d bytes (%.2f KB)\n",
                output.length(), output.length() / 1024.0);
        System.out.printf("✓ Estimated Tokens:  ~%d\n", output.length() / 4);
        System.out.printf("✓ Applications:      %d\n", appContext.windowGroups.size());
        System.out.printf("✓ Total Elements:    %d\n", contextElements.size());
        System.out.println("=".repeat(60));
    }

    public void exportToFile(String format, String userIntent, String filename) {
        String output;
        switch (format.toLowerCase()) {
            case FORMAT_SCHEMA:
                output = encodeSchemaFormat(userIntent);
                break;
            case FORMAT_COMPACT:
                output = encodeCompactFormat(userIntent);
                break;
            case FORMAT_JSON:
            default:
                output = encodeJsonFormat(userIntent);
                break;
        }

        try (PrintWriter writer = new PrintWriter(new FileWriter(filename))) {
            writer.println(output);
            System.out.printf("\n✓ Exported to: %s\n", filename);
        } catch (IOException e) {
            System.err.printf("✗ Failed to export: %s\n", e.getMessage());
        }
    }

    // ========================================================================
    // MAIN
    // ========================================================================
    public static void main(String[] args) {
        System.out.println("\n" + "█".repeat(60));
        System.out.println("  UI COORDINATOR - HIERARCHICAL MODE");
        System.out.println("█".repeat(60));

        CoordinateMap coordinator = new CoordinateMap();
        Scanner scanner = new Scanner(System.in);

        try {
            // PHASE 1: Read from C++ pipe
            if (!coordinator.readFromPipe()) {
                System.err.println("\n✗ FATAL: Failed to read from C++ pipe");
                return;
            }

            // PHASE 2: Display raw received data sample
            coordinator.printReceivedData();

            // PHASE 3: Display hierarchical grouping
            coordinator.printCategorizedElements();

            // Get user intent
            System.out.println("\n" + "=".repeat(60));
            System.out.println("  USER INPUT REQUIRED");
            System.out.println("=".repeat(60));
            System.out.print("Enter your command: ");
            String intent = scanner.nextLine().trim();

            if (intent.isEmpty()) {
                intent = "Click the login button";
                System.out.println("(Using default: " + intent + ")");
            }

            // PHASE 4: Compare all formats
            coordinator.compareFormats(intent);

            // Choose format
            System.out.println("\n" + "=".repeat(60));
            System.out.println("  FORMAT SELECTION");
            System.out.println("=".repeat(60));
            System.out.println("Available formats:");
            System.out.println("  1. JSON     - Hierarchical structure (all apps)");
            System.out.println("  2. SCHEMA   - Compressed hierarchical (~70% smaller)");
            System.out.println("  3. COMPACT  - Ultra-compressed (~75% smaller)");
            System.out.print("\nSelect format (1-3) or press Enter for SCHEMA: ");

            String formatChoice = scanner.nextLine().trim();
            String selectedFormat = FORMAT_SCHEMA;

            switch (formatChoice) {
                case "1":
                    selectedFormat = FORMAT_JSON;
                    break;
                case "3":
                    selectedFormat = FORMAT_COMPACT;
                    break;
                case "2":
                case "":
                    selectedFormat = FORMAT_SCHEMA;
                    break;
            }

            // Display final package
            coordinator.printFormat(selectedFormat, intent);

            // Optional: Export to file
            System.out.print("\nExport to file? (y/n): ");
            String export = scanner.nextLine().trim().toLowerCase();
            if (export.equals("y") || export.equals("yes")) {
                String extension = selectedFormat.equals(FORMAT_JSON) ? "json" : "txt";
                String filename = "ai_package_" + selectedFormat + "_" +
                        System.currentTimeMillis() + "." + extension;
                coordinator.exportToFile(selectedFormat, intent, filename);
            }

            System.out.println("\n" + "█".repeat(60));
            System.out.println("  ✓ READY FOR AI PROCESSING");
            System.out.println("█".repeat(60));
            System.out.println("\nHierarchical structure:");
            System.out.println("  • ALL applications listed (active + background)");
            System.out.println("  • Each app shows its windows/tabs");
            System.out.println("  • Elements grouped by parent app/window/tab");
            System.out.println("  • AI can target specific apps or switch between them");

        } finally {
            scanner.close();
        }
    }
}
