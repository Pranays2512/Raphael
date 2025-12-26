// read_ui_hash_production.cpp - Production-Grade Vision + UI Hashing + Java IPC
#include <Windows.h>
#include <UIAutomation.h>
#include <wrl/client.h>
#include <iostream>
#include <string>
#include <vector>
#include <iomanip>
#include <chrono>
#include <sstream>

#pragma comment(lib, "ole32.lib")
#pragma comment(lib, "uiautomationcore.lib")
#pragma comment(lib, "user32.lib")
#pragma comment(lib, "oleaut32.lib")

using namespace Microsoft::WRL;

// ============================================================================
// CONFIGURATION
// ============================================================================
#define DEBUG_OUTPUT 0 // Set to 0 for production (no console spam)
#define MAX_DEPTH 25
#define MAX_TEXT_LENGTH 500  // Prevent hash bloat from large text fields
#define ENABLE_RETRY 1
#define MAX_RETRIES 2
#define PIPE_NAME "\\\\.\\pipe\\UIAutomationPipe"

// ============================================================================
// DETERMINISTIC HASH: FNV-1a (64-bit)
// ============================================================================
constexpr uint64_t FNV_OFFSET_BASIS = 14695981039346656037ULL;
constexpr uint64_t FNV_PRIME = 1099511628211ULL;

inline uint64_t FNVHash(const void* data, size_t length, uint64_t hash = FNV_OFFSET_BASIS) {
    const unsigned char* bytes = static_cast<const unsigned char*>(data);
    for (size_t i = 0; i < length; ++i) {
        hash ^= bytes[i];
        hash *= FNV_PRIME;
    }
    return hash;
}

inline uint64_t HashString(const std::wstring& str) {
    return FNVHash(str.data(), str.size() * sizeof(wchar_t));
}

inline uint64_t HashInt(int value) {
    return FNVHash(&value, sizeof(value));
}

inline uint64_t HashLong(long value) {
    return FNVHash(&value, sizeof(value));
}

inline uint64_t HashBool(bool value) {
    return FNVHash(&value, sizeof(value));
}

// Combine hashes deterministically
inline void HashCombine(uint64_t& seed, uint64_t value) {
    seed ^= value + 0x9e3779b97f4a7c15ULL + (seed << 12) + (seed >> 4);
}

// ============================================================================
// HELPERS
// ============================================================================
std::wstring CleanString(BSTR bstr) {
    if (!bstr) return L"";
    std::wstring result(bstr);
    // Truncate long text to prevent hash bloat
    if (result.length() > MAX_TEXT_LENGTH) {
        result = result.substr(0, MAX_TEXT_LENGTH) + L"...";
    }
    return result;
}

std::wstring GetRoleString(CONTROLTYPEID id) {
    switch (id) {
        case UIA_ButtonControlTypeId: return L"Button";
        case UIA_EditControlTypeId: return L"Input";
        case UIA_WindowControlTypeId: return L"Window";
        case UIA_TextControlTypeId: return L"Label";
        case UIA_ImageControlTypeId: return L"Image";
        case UIA_DocumentControlTypeId: return L"Document";
        case UIA_GroupControlTypeId: return L"Group";
        case UIA_PaneControlTypeId: return L"Pane";
        case UIA_ListControlTypeId: return L"List";
        case UIA_ListItemControlTypeId: return L"Item";
        case UIA_MenuBarControlTypeId: return L"Menu";
        case UIA_ScrollBarControlTypeId: return L"Scroll";
        case UIA_TabControlTypeId: return L"Tabs";
        case UIA_TabItemControlTypeId: return L"Tab";
        case UIA_CheckBoxControlTypeId: return L"Checkbox";
        case UIA_ComboBoxControlTypeId: return L"Dropdown";
        case UIA_RadioButtonControlTypeId: return L"Radio";
        case UIA_TreeControlTypeId: return L"Tree";
        case UIA_TreeItemControlTypeId: return L"TreeItem";
        case UIA_ToolBarControlTypeId: return L"Toolbar";
        case UIA_MenuControlTypeId: return L"Menu";
        case UIA_MenuItemControlTypeId: return L"MenuItem";
        case UIA_HyperlinkControlTypeId: return L"Link";
        default: return L"Element";
    }
}

// ============================================================================
// JSON ESCAPE HELPER
// ============================================================================
std::wstring EscapeJSON(const std::wstring& str) {
    std::wstring result;
    for (wchar_t c : str) {
        switch (c) {
            case L'\"': result += L"\\\""; break;
            case L'\\': result += L"\\\\"; break;
            case L'\n': result += L"\\n"; break;
            case L'\r': result += L"\\r"; break;
            case L'\t': result += L"\\t"; break;
            default: 
                if (c >= 32 && c < 127) result += c;
                break;
        }
    }
    return result;
}

// ============================================================================
// GLOBAL STATE
// ============================================================================
struct ScanStats {
    int totalElements = 0;
    int skippedOffscreen = 0;
    int errors = 0;
    int retries = 0;
};

uint64_t g_ScreenHash = FNV_OFFSET_BASIS;
ScanStats g_Stats;
HANDLE g_Pipe = INVALID_HANDLE_VALUE;

// ============================================================================
// SEND ELEMENT TO JAVA VIA PIPE
// ============================================================================
void SendElementToJava(
    const std::wstring& type,
    const std::wstring& text,
    const RECT& rect,
    BOOL isEnabled,
    BOOL hasFocus,
    const std::wstring& value,
    int toggleState,
    BOOL isSelected
) {
    if (g_Pipe == INVALID_HANDLE_VALUE) return;

    // Build JSON line
    std::wstringstream json;
    json << L"{";
    json << L"\"type\":\"" << EscapeJSON(type) << L"\",";
    json << L"\"text\":\"" << EscapeJSON(text) << L"\",";
    json << L"\"x\":" << rect.left << L",";
    json << L"\"y\":" << rect.top << L",";
    json << L"\"w\":" << (rect.right - rect.left) << L",";
    json << L"\"h\":" << (rect.bottom - rect.top) << L",";
    json << L"\"enabled\":" << (isEnabled ? L"true" : L"false") << L",";
    json << L"\"focused\":" << (hasFocus ? L"true" : L"false");
    
    if (!value.empty()) {
        json << L",\"value\":\"" << EscapeJSON(value) << L"\"";
    }
    if (toggleState >= 0) {
        json << L",\"checked\":" << (toggleState == 1 ? L"true" : L"false");
    }
    if (isSelected) {
        json << L",\"selected\":true";
    }
    
    json << L"}\n";

    // Convert to UTF-8
    std::wstring wstr = json.str();
    int len = WideCharToMultiByte(CP_UTF8, 0, wstr.c_str(), -1, nullptr, 0, nullptr, nullptr);
    if (len <= 0) return;
    
    std::vector<char> utf8(len);
    WideCharToMultiByte(CP_UTF8, 0, wstr.c_str(), -1, &utf8[0], len, nullptr, nullptr);

    // Write to pipe
    DWORD written;
    WriteFile(g_Pipe, utf8.data(), utf8.size() - 1, &written, nullptr);
}

// ============================================================================
// RECURSIVE TREE WALKER WITH FULL STATE CAPTURE
// ============================================================================
void WalkTreeRecursive(
    IUIAutomation* automation,
    IUIAutomationElement* parent,
    IUIAutomationCacheRequest* cacheReq,
    IUIAutomationCondition* filterCond,
    int depth
) {
    if (depth > MAX_DEPTH) return;

    ComPtr<IUIAutomationElementArray> children;
    HRESULT hr = parent->FindAllBuildCache(TreeScope_Children, filterCond, cacheReq, &children);

    // Retry logic for transient COM failures
    #if ENABLE_RETRY
    int retryCount = 0;
    while (FAILED(hr) && retryCount < MAX_RETRIES) {
        Sleep(10); // Brief pause
        hr = parent->FindAllBuildCache(TreeScope_Children, filterCond, cacheReq, &children);
        retryCount++;
        g_Stats.retries++;
    }
    #endif

    if (FAILED(hr) || !children) {
        g_Stats.errors++;
        return;
    }

    int length = 0;
    children->get_Length(&length);

    for (int i = 0; i < length; ++i) {
        IUIAutomationElement* rawChild = nullptr;
        if (FAILED(children->GetElement(i, &rawChild)) || !rawChild) {
            g_Stats.errors++;
            continue;
        }

        ComPtr<IUIAutomationElement> child;
        child.Attach(rawChild);
        g_Stats.totalElements++;

        // ====================================================================
        // ELEMENT-LEVEL VISIBILITY CHECK
        // ====================================================================
        BOOL isOffscreen = FALSE;
        if (SUCCEEDED(child->get_CachedIsOffscreen(&isOffscreen)) && isOffscreen) {
            g_Stats.skippedOffscreen++;
            continue;
        }

        // ====================================================================
        // READ CORE PROPERTIES
        // ====================================================================
        RECT rect = {0};
        child->get_CachedBoundingRectangle(&rect);
        
        CONTROLTYPEID type = 0;
        child->get_CachedControlType(&type);

        BSTR nameBstr = nullptr;
        child->get_CachedName(&nameBstr);
        std::wstring name = CleanString(nameBstr);
        SysFreeString(nameBstr);

        BSTR automationIdBstr = nullptr;
        child->get_CachedAutomationId(&automationIdBstr);
        std::wstring automationId = CleanString(automationIdBstr);
        SysFreeString(automationIdBstr);

        BSTR helpTextBstr = nullptr;
        child->get_CachedHelpText(&helpTextBstr);
        std::wstring helpText = CleanString(helpTextBstr);
        SysFreeString(helpTextBstr);

        // ====================================================================
        // READ INTERACTION STATE
        // ====================================================================
        BOOL isEnabled = TRUE;
        child->get_CachedIsEnabled(&isEnabled);

        BOOL isKeyboardFocusable = FALSE;
        child->get_CachedIsKeyboardFocusable(&isKeyboardFocusable);

        BOOL hasKeyboardFocus = FALSE;
        child->get_CachedHasKeyboardFocus(&hasKeyboardFocus);

        BOOL isPassword = FALSE;
        child->get_CachedIsPassword(&isPassword);

        // ====================================================================
        // READ VALUE PATTERN
        // ====================================================================
        std::wstring value = L"";
        ComPtr<IUnknown> valuePatternObj;
        if (SUCCEEDED(child->GetCachedPattern(UIA_ValuePatternId, &valuePatternObj)) && valuePatternObj) {
            ComPtr<IUIAutomationValuePattern> valPattern;
            if (SUCCEEDED(valuePatternObj.As(&valPattern)) && valPattern) {
                BSTR valBstr = nullptr;
                if (SUCCEEDED(valPattern->get_CachedValue(&valBstr))) {
                    value = CleanString(valBstr);
                    SysFreeString(valBstr);
                }
            }
        }

        // ====================================================================
        // READ TOGGLE PATTERN (Checkboxes, Toggles)
        // ====================================================================
        int toggleState = -1;
        ComPtr<IUnknown> togglePatternObj;
        if (SUCCEEDED(child->GetCachedPattern(UIA_TogglePatternId, &togglePatternObj)) && togglePatternObj) {
            ComPtr<IUIAutomationTogglePattern> togglePattern;
            if (SUCCEEDED(togglePatternObj.As(&togglePattern)) && togglePattern) {
                ToggleState state;
                if (SUCCEEDED(togglePattern->get_CachedToggleState(&state))) {
                    toggleState = static_cast<int>(state);
                }
            }
        }

        // ====================================================================
        // READ EXPAND/COLLAPSE PATTERN (Trees, Accordions)
        // ====================================================================
        int expandState = -1;
        ComPtr<IUnknown> expandPatternObj;
        if (SUCCEEDED(child->GetCachedPattern(UIA_ExpandCollapsePatternId, &expandPatternObj)) && expandPatternObj) {
            ComPtr<IUIAutomationExpandCollapsePattern> expandPattern;
            if (SUCCEEDED(expandPatternObj.As(&expandPattern)) && expandPattern) {
                ExpandCollapseState state;
                if (SUCCEEDED(expandPattern->get_CachedExpandCollapseState(&state))) {
                    expandState = static_cast<int>(state);
                }
            }
        }

        // ====================================================================
        // READ SELECTION PATTERN (Selected items in lists/dropdowns)
        // ====================================================================
        BOOL isSelected = FALSE;
        ComPtr<IUnknown> selectionItemPatternObj;
        if (SUCCEEDED(child->GetCachedPattern(UIA_SelectionItemPatternId, &selectionItemPatternObj)) && selectionItemPatternObj) {
            ComPtr<IUIAutomationSelectionItemPattern> selPattern;
            if (SUCCEEDED(selectionItemPatternObj.As(&selPattern)) && selPattern) {
                selPattern->get_CachedIsSelected(&isSelected);
            }
        }

        // ====================================================================
        // HASH CALCULATION - DETERMINISTIC & COMPREHENSIVE
        // ====================================================================
        // Hierarchy context (depth + sibling order)
        HashCombine(g_ScreenHash, HashInt(depth));
        HashCombine(g_ScreenHash, HashInt(i)); // Sibling position

        // Element identity
        HashCombine(g_ScreenHash, HashInt(type));
        HashCombine(g_ScreenHash, HashString(name));
        HashCombine(g_ScreenHash, HashString(automationId));
        HashCombine(g_ScreenHash, HashString(helpText));

        // Geometry (width/height, not absolute coords for stability)
        long width = rect.right - rect.left;
        long height = rect.bottom - rect.top;
        HashCombine(g_ScreenHash, HashLong(width));
        HashCombine(g_ScreenHash, HashLong(height));

        // State properties
        HashCombine(g_ScreenHash, HashString(value));
        HashCombine(g_ScreenHash, HashBool(isEnabled));
        HashCombine(g_ScreenHash, HashBool(isKeyboardFocusable));
        HashCombine(g_ScreenHash, HashBool(hasKeyboardFocus));
        HashCombine(g_ScreenHash, HashBool(isPassword));
        HashCombine(g_ScreenHash, HashBool(isSelected));
        HashCombine(g_ScreenHash, HashInt(toggleState));
        HashCombine(g_ScreenHash, HashInt(expandState));

        // ====================================================================
        // SEND TO JAVA
        // ====================================================================
        SendElementToJava(
            GetRoleString(type),
            name,
            rect,
            isEnabled,
            hasKeyboardFocus,
            value,
            toggleState,
            isSelected
        );

        // ====================================================================
        // DEBUG OUTPUT (Conditional)
        // ====================================================================
        #if DEBUG_OUTPUT
        {
            std::wstring indent(depth * 2, L' ');
            std::wstring displayText = name;
            
            if (!value.empty() && value != name) 
                displayText += L" [Val:" + value + L"]";
            if (!isEnabled) 
                displayText += L" [DISABLED]";
            if (hasKeyboardFocus) 
                displayText += L" [FOCUSED]";
            if (isPassword) 
                displayText += L" [PASSWORD]";
            if (toggleState == 1) 
                displayText += L" [CHECKED]";
            if (isSelected) 
                displayText += L" [SELECTED]";
            
            std::wcout << indent 
                       << L"[" << GetRoleString(type) << L"] "
                       << L"\"" << displayText << L"\" "
                       << L"(" << width << L"x" << height << L")\n";
        }
        #endif

        // ====================================================================
        // RECURSE
        // ====================================================================
        WalkTreeRecursive(automation, child.Get(), cacheReq, filterCond, depth + 1);
    }
}

// ============================================================================
// MAIN
// ============================================================================
int main() {
    SetConsoleOutputCP(CP_UTF8);
    std::wcout.imbue(std::locale(""));
    
    auto startTime = std::chrono::high_resolution_clock::now();

    // Initialize COM
    HRESULT hrInit = CoInitializeEx(nullptr, COINIT_MULTITHREADED);
    if (FAILED(hrInit)) {
        std::wcout << L"ERROR: Failed to initialize COM. HRESULT: 0x" 
                   << std::hex << hrInit << std::dec << L"\n";
        return 1;
    }

    ComPtr<IUIAutomation> automation;
    HRESULT hrCreate = CoCreateInstance(CLSID_CUIAutomation, nullptr, CLSCTX_INPROC_SERVER, 
                                        IID_IUIAutomation, (void**)&automation);
    if (FAILED(hrCreate) || !automation) {
        std::wcout << L"ERROR: Failed to create IUIAutomation. HRESULT: 0x" 
                   << std::hex << hrCreate << std::dec << L"\n";
        CoUninitialize();
        return 1;
    }

    // ========================================================================
    // CREATE NAMED PIPE FOR JAVA COMMUNICATION
    // ========================================================================
    g_Pipe = CreateNamedPipeA(
        PIPE_NAME,
        PIPE_ACCESS_OUTBOUND,
        PIPE_TYPE_BYTE | PIPE_WAIT,
        1,
        65536,  // 64KB output buffer
        0,      // Input buffer (not used)
        0,      // Default timeout
        nullptr
    );

    if (g_Pipe == INVALID_HANDLE_VALUE) {
        std::wcout << L"WARNING: Failed to create pipe. Data won't be sent to Java.\n";
    } else {
        std::wcout << L"Waiting for Java to connect to pipe...\n";
        if (!ConnectNamedPipe(g_Pipe, nullptr)) {
            DWORD err = GetLastError();
            if (err != ERROR_PIPE_CONNECTED) {
                std::wcout << L"WARNING: Java didn't connect (Error: " << err << L"). Continuing anyway.\n";
                CloseHandle(g_Pipe);
                g_Pipe = INVALID_HANDLE_VALUE;
            } else {
                std::wcout << L"Java connected successfully!\n";
            }
        } else {
            std::wcout << L"Java connected successfully!\n";
        }
    }

    // ========================================================================
    // CACHE REQUEST - ALL CRITICAL PROPERTIES
    // ========================================================================
    ComPtr<IUIAutomationCacheRequest> cacheReq;
    automation->CreateCacheRequest(&cacheReq);
    cacheReq->put_TreeScope(TreeScope_Element);
    
    // Core properties
    cacheReq->AddProperty(UIA_NamePropertyId);
    cacheReq->AddProperty(UIA_ControlTypePropertyId);
    cacheReq->AddProperty(UIA_BoundingRectanglePropertyId);
    cacheReq->AddProperty(UIA_AutomationIdPropertyId);
    cacheReq->AddProperty(UIA_HelpTextPropertyId);
    
    // Interaction state
    cacheReq->AddProperty(UIA_IsEnabledPropertyId);
    cacheReq->AddProperty(UIA_IsKeyboardFocusablePropertyId);
    cacheReq->AddProperty(UIA_HasKeyboardFocusPropertyId);
    cacheReq->AddProperty(UIA_IsPasswordPropertyId);
    cacheReq->AddProperty(UIA_IsOffscreenPropertyId);
    
    // Patterns
    cacheReq->AddPattern(UIA_ValuePatternId);
    cacheReq->AddProperty(UIA_ValueValuePropertyId);
    cacheReq->AddPattern(UIA_TogglePatternId);
    cacheReq->AddProperty(UIA_ToggleToggleStatePropertyId);
    cacheReq->AddPattern(UIA_SelectionItemPatternId);
    cacheReq->AddProperty(UIA_SelectionItemIsSelectedPropertyId);
    cacheReq->AddPattern(UIA_ExpandCollapsePatternId);
    cacheReq->AddProperty(UIA_ExpandCollapseExpandCollapseStatePropertyId);

    // ========================================================================
    // FILTER - VISIBLE ELEMENTS ONLY
    // ========================================================================
    VARIANT vFalse;
    vFalse.vt = VT_BOOL;
    vFalse.boolVal = VARIANT_FALSE;
    ComPtr<IUIAutomationCondition> visibleCond;
    automation->CreatePropertyCondition(UIA_IsOffscreenPropertyId, vFalse, &visibleCond);

    // ========================================================================
    // GET ROOT ELEMENT
    // ========================================================================
    ComPtr<IUIAutomationElement> root;
    if (FAILED(automation->GetRootElement(&root)) || !root) {
        std::wcout << L"ERROR: Failed to get root element.\n";
        if (g_Pipe != INVALID_HANDLE_VALUE) CloseHandle(g_Pipe);
        CoUninitialize();
        return 1;
    }

    #if DEBUG_OUTPUT
    std::wcout << L"====================================\n";
    std::wcout << L"  PRODUCTION UI STATE SCANNER\n";
    std::wcout << L"====================================\n\n";
    #endif

    // ========================================================================
    // RUN SCAN
    // ========================================================================
    g_ScreenHash = FNV_OFFSET_BASIS; // Reset
    g_Stats = ScanStats(); // Reset stats
    
    WalkTreeRecursive(automation.Get(), root.Get(), cacheReq.Get(), visibleCond.Get(), 0);

    auto endTime = std::chrono::high_resolution_clock::now();
    auto duration = std::chrono::duration_cast<std::chrono::milliseconds>(endTime - startTime);

    // ========================================================================
    // SEND END MARKER TO JAVA
    // ========================================================================
    if (g_Pipe != INVALID_HANDLE_VALUE) {
        std::stringstream endMarker;
        endMarker << "{\"__END__\":true,";
        endMarker << "\"hash\":" << g_ScreenHash << ",";
        endMarker << "\"totalElements\":" << g_Stats.totalElements << ",";
        endMarker << "\"scanTime\":" << duration.count() << "}\n";
        
        std::string msg = endMarker.str();
        DWORD written;
        WriteFile(g_Pipe, msg.c_str(), msg.length(), &written, nullptr);
        
        FlushFileBuffers(g_Pipe);
        DisconnectNamedPipe(g_Pipe);
        CloseHandle(g_Pipe);
        
        std::wcout << L"\nData sent to Java successfully!\n";
    }

    // ========================================================================
    // PRINT RESULTS
    // ========================================================================
    std::cout << "\n\n";
    std::cout << "====================================\n";
    std::cout << "  UI STATE HASH RESULT\n";
    std::cout << "====================================\n";
    std::cout << "Hash (FNV-1a 64-bit): " << g_ScreenHash << "\n";
    std::cout << "------------------------------------\n";
    std::cout << "Total Elements:       " << g_Stats.totalElements << "\n";
    std::cout << "Skipped (Offscreen):  " << g_Stats.skippedOffscreen << "\n";
    std::cout << "Errors:               " << g_Stats.errors << "\n";
    std::cout << "Retries:              " << g_Stats.retries << "\n";
    std::cout << "Scan Time:            " << duration.count() << " ms\n";
    std::cout << "====================================\n";

    CoUninitialize();
    
    std::cout << "\nPress Enter to exit...";
    std::cin.get();
    return 0;
}