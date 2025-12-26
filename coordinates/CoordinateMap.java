// coordinates/CoordinateMap.java
package coordinates;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.io.*;
import java.util.*;

public class CoordinateMap {
    
    // UI Element data structure
    static class UIElement {
        String type;
        String text;
        int x, y, w, h;
        boolean enabled;
        boolean focused;
        String value;
        Boolean checked;
        Boolean selected;
        
        boolean isActionable() {
            return enabled && (
                type.equals("Button") ||
                type.equals("Link") ||
                type.equals("Input") ||
                type.equals("Checkbox") ||
                type.equals("Radio") ||
                type.equals("Dropdown") ||
                type.equals("MenuItem")
            );
        }
        
        @Override
        public String toString() {
            return String.format("[%s] \"%s\" at (%d,%d) %dx%d %s",
                type, text, x, y, w, h, enabled ? "✓" : "✗");
        }
    }
    
    private static final String PIPE_NAME = "\\\\.\\pipe\\UIAutomationPipe";
    private List<UIElement> allElements = new ArrayList<>();
    private List<UIElement> actionableElements = new ArrayList<>();
    
    public void readFromPipe() {
        System.out.println("Java: Connecting to C++ pipe...");
        
        try (RandomAccessFile pipe = new RandomAccessFile(PIPE_NAME, "r")) {
            System.out.println("Java: Connected! Reading UI elements...");
            
            Gson gson = new Gson();
            String line;
            int count = 0;
            
            while ((line = pipe.readLine()) != null) {
                try {
                    JsonObject json = gson.fromJson(line, JsonObject.class);
                    
                    // Check for end marker
                    if (json.has("__END__")) {
                        long hash = json.get("hash").getAsLong();
                        int totalElements = json.get("totalElements").getAsInt();
                        long scanTime = json.get("scanTime").getAsLong();
                        
                        System.out.println("\n========================================");
                        System.out.println("  SCAN COMPLETE");
                        System.out.println("========================================");
                        System.out.println("Hash: " + hash);
                        System.out.println("Total Elements: " + totalElements);
                        System.out.println("Scan Time: " + scanTime + " ms");
                        System.out.println("========================================\n");
                        break;
                    }
                    
                    // Parse UI element
                    UIElement elem = gson.fromJson(line, UIElement.class);
                    allElements.add(elem);
                    
                    if (elem.isActionable()) {
                        actionableElements.add(elem);
                    }
                    
                    count++;
                    if (count % 50 == 0) {
                        System.out.print(".");
                    }
                    
                } catch (Exception e) {
                    System.err.println("Error parsing line: " + line);
                }
            }
            
            System.out.println("\n\nJava: Received " + allElements.size() + " total elements");
            System.out.println("Java: Filtered to " + actionableElements.size() + " actionable elements");
            
        } catch (FileNotFoundException e) {
            System.err.println("ERROR: Pipe not found. Is C++ running?");
        } catch (IOException e) {
            System.err.println("ERROR: " + e.getMessage());
        }
    }
    
    public void printActionableElements() {
        System.out.println("\n========================================");
        System.out.println("  ACTIONABLE ELEMENTS");
        System.out.println("========================================");
        
        for (int i = 0; i < actionableElements.size(); i++) {
            UIElement elem = actionableElements.get(i);
            System.out.printf("%3d. %s\n", i + 1, elem);
        }
    }
    
    public void processWithIntent(String userIntent) {
        System.out.println("\n========================================");
        System.out.println("  INTENT PROCESSING");
        System.out.println("========================================");
        System.out.println("User Intent: " + userIntent);
        
        // Create package for AI
        Map<String, Object> aiPackage = new HashMap<>();
        aiPackage.put("user_command", userIntent);
        
        // Add context (you can enhance this)
        Map<String, String> context = new HashMap<>();
        context.put("window", "Active Window");
        aiPackage.put("context", context);
        
        // Add actionable elements
        List<Map<String, Object>> elementsForAI = new ArrayList<>();
        for (int i = 0; i < actionableElements.size(); i++) {
            UIElement elem = actionableElements.get(i);
            Map<String, Object> elemMap = new HashMap<>();
            elemMap.put("id", i + 1);
            elemMap.put("type", elem.type);
            elemMap.put("text", elem.text);
            elemMap.put("x", elem.x);
            elemMap.put("y", elem.y);
            elemMap.put("w", elem.w);
            elemMap.put("h", elem.h);
            if (elem.value != null) elemMap.put("value", elem.value);
            if (elem.checked != null) elemMap.put("checked", elem.checked);
            if (elem.selected != null) elemMap.put("selected", elem.selected);
            
            elementsForAI.add(elemMap);
        }
        aiPackage.put("actionable_elements", elementsForAI);
        
        // Convert to JSON
        Gson gson = new Gson();
        String jsonForAI = gson.toJson(aiPackage);
        
        System.out.println("\nPackage for AI (first 500 chars):");
        System.out.println(jsonForAI.substring(0, Math.min(500, jsonForAI.length())) + "...");
        System.out.println("\nTotal size: " + jsonForAI.length() + " characters");
        
        // TODO: Send to AI here
        System.out.println("\n[Ready to send to AI - implement API call here]");
    }
    
    public static void main(String[] args) {
        CoordinateMap mapper = new CoordinateMap();
        
        // Read from C++ pipe
        mapper.readFromPipe();
        
        // Print actionable elements
        mapper.printActionableElements();
        
        // Get user intent from console
        Scanner scanner = new Scanner(System.in);
        System.out.print("\nEnter your command (e.g., 'buy this product'): ");
        String intent = scanner.nextLine();
        
        // Process with intent
        mapper.processWithIntent(intent);
        
        scanner.close();
    }
}