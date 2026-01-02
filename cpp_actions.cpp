// cpp_actions.cpp - Production-Grade Native Action Executor
#include <Windows.h>
#include <UIAutomation.h>
#include <wrl/client.h>
#include <iostream>
#include <string>
#include <map>
#include <chrono>
#include <thread>

#pragma comment(lib, "ole32.lib")
#pragma comment(lib, "uiautomationcore.lib")
#pragma comment(lib, "user32.lib")

using namespace Microsoft::WRL;

// ============================================================================
// CONFIGURATION
// ============================================================================
#define DEFAULT_DELAY_MS 100
#define CLICK_DELAY_MS 50
#define TYPE_DELAY_MS 30
#define MAX_RETRY_ATTEMPTS 3
#define ELEMENT_WAIT_TIMEOUT_MS 5000

// ============================================================================
// ACTION TYPES
// ============================================================================
enum class ActionType {
    CLICK,
    DOUBLE_CLICK,
    RIGHT_CLICK,
    TYPE_TEXT,
    SELECT_OPTION,
    CHECK,
    UNCHECK,
    TOGGLE,
    SCROLL,
    WAIT,
    MOVE_MOUSE,
    PRESS_KEY,
    UNKNOWN
};

// ============================================================================
// RESULT CODES
// ============================================================================
enum class ResultCode {
    SUCCESS = 0,
    ELEMENT_NOT_FOUND = 1,
    ACTION_FAILED = 2,
    INVALID_PARAMETERS = 3,
    TIMEOUT = 4,
    EXCEPTION = 5
};

// ============================================================================
// UTILITIES
// ============================================================================
std::wstring StringToWString(const std::string& str) {
    if (str.empty()) return L"";
    int size = MultiByteToWideChar(CP_UTF8, 0, str.c_str(), -1, nullptr, 0);
    std::wstring wstr(size, 0);
    MultiByteToWideChar(CP_UTF8, 0, str.c_str(), -1, &wstr[0], size);
    return wstr;
}

void LogInfo(const std::string& msg) {
    std::cout << "[INFO] " << msg << std::endl;
}

void LogError(const std::string& msg) {
    std::cerr << "[ERROR] " << msg << std::endl;
}

void LogSuccess(const std::string& msg) {
    std::cout << "[SUCCESS] " << msg << std::endl;
}

// ============================================================================
// MOUSE OPERATIONS
// ============================================================================
class MouseController {
public:
    static bool MoveTo(int x, int y) {
        LogInfo("Moving mouse to (" + std::to_string(x) + ", " + std::to_string(y) + ")");
        SetCursorPos(x, y);
        std::this_thread::sleep_for(std::chrono::milliseconds(DEFAULT_DELAY_MS));
        return true;
    }

    static bool Click(int x, int y) {
        LogInfo("Clicking at (" + std::to_string(x) + ", " + std::to_string(y) + ")");

        // Move to position
        SetCursorPos(x, y);
        std::this_thread::sleep_for(std::chrono::milliseconds(DEFAULT_DELAY_MS));

        // Mouse down
        INPUT input = {0};
        input.type = INPUT_MOUSE;
        input.mi.dwFlags = MOUSEEVENTF_LEFTDOWN;
        SendInput(1, &input, sizeof(INPUT));

        std::this_thread::sleep_for(std::chrono::milliseconds(CLICK_DELAY_MS));

        // Mouse up
        ZeroMemory(&input, sizeof(INPUT));
        input.type = INPUT_MOUSE;
        input.mi.dwFlags = MOUSEEVENTF_LEFTUP;
        SendInput(1, &input, sizeof(INPUT));

        std::this_thread::sleep_for(std::chrono::milliseconds(DEFAULT_DELAY_MS));

        LogSuccess("Click completed");
        return true;
    }

    static bool DoubleClick(int x, int y) {
        LogInfo("Double-clicking at (" + std::to_string(x) + ", " + std::to_string(y) + ")");

        Click(x, y);
        std::this_thread::sleep_for(std::chrono::milliseconds(50));
        Click(x, y);

        LogSuccess("Double-click completed");
        return true;
    }

    static bool RightClick(int x, int y) {
        LogInfo("Right-clicking at (" + std::to_string(x) + ", " + std::to_string(y) + ")");

        SetCursorPos(x, y);
        std::this_thread::sleep_for(std::chrono::milliseconds(DEFAULT_DELAY_MS));

        INPUT input = {0};
        input.type = INPUT_MOUSE;
        input.mi.dwFlags = MOUSEEVENTF_RIGHTDOWN;
        SendInput(1, &input, sizeof(INPUT));

        std::this_thread::sleep_for(std::chrono::milliseconds(CLICK_DELAY_MS));

        ZeroMemory(&input, sizeof(INPUT));
        input.type = INPUT_MOUSE;
        input.mi.dwFlags = MOUSEEVENTF_RIGHTUP;
        SendInput(1, &input, sizeof(INPUT));

        LogSuccess("Right-click completed");
        return true;
    }

    static bool Scroll(int amount) {
        LogInfo("Scrolling " + std::to_string(amount) + " units");

        INPUT input = {0};
        input.type = INPUT_MOUSE;
        input.mi.dwFlags = MOUSEEVENTF_WHEEL;
        input.mi.mouseData = amount * 120; // WHEEL_DELTA = 120
        SendInput(1, &input, sizeof(INPUT));

        std::this_thread::sleep_for(std::chrono::milliseconds(DEFAULT_DELAY_MS));

        LogSuccess("Scroll completed");
        return true;
    }
};

// ============================================================================
// KEYBOARD OPERATIONS
// ============================================================================
class KeyboardController {
public:
    static bool TypeText(const std::string& text) {
        LogInfo("Typing text: " + text);

        std::wstring wtext = StringToWString(text);

        for (wchar_t ch : wtext) {
            INPUT input[2] = {0};

            // Key down
            input[0].type = INPUT_KEYBOARD;
            input[0].ki.wVk = 0;
            input[0].ki.wScan = ch;
            input[0].ki.dwFlags = KEYEVENTF_UNICODE;

            // Key up
            input[1].type = INPUT_KEYBOARD;
            input[1].ki.wVk = 0;
            input[1].ki.wScan = ch;
            input[1].ki.dwFlags = KEYEVENTF_UNICODE | KEYEVENTF_KEYUP;

            SendInput(2, input, sizeof(INPUT));

            std::this_thread::sleep_for(std::chrono::milliseconds(TYPE_DELAY_MS));
        }

        LogSuccess("Text typed");
        return true;
    }

    static bool PressKey(WORD vkCode, bool ctrl = false, bool shift = false, bool alt = false) {
        LogInfo("Pressing key: " + std::to_string(vkCode));

        std::vector<INPUT> inputs;

        // Press modifiers
        if (ctrl) {
            INPUT input = {0};
            input.type = INPUT_KEYBOARD;
            input.ki.wVk = VK_CONTROL;
            inputs.push_back(input);
        }
        if (shift) {
            INPUT input = {0};
            input.type = INPUT_KEYBOARD;
            input.ki.wVk = VK_SHIFT;
            inputs.push_back(input);
        }
        if (alt) {
            INPUT input = {0};
            input.type = INPUT_KEYBOARD;
            input.ki.wVk = VK_MENU;
            inputs.push_back(input);
        }

        // Press main key
        INPUT input = {0};
        input.type = INPUT_KEYBOARD;
        input.ki.wVk = vkCode;
        inputs.push_back(input);

        // Release main key
        input.ki.dwFlags = KEYEVENTF_KEYUP;
        inputs.push_back(input);

        // Release modifiers
        if (alt) {
            INPUT input = {0};
            input.type = INPUT_KEYBOARD;
            input.ki.wVk = VK_MENU;
            input.ki.dwFlags = KEYEVENTF_KEYUP;
            inputs.push_back(input);
        }
        if (shift) {
            INPUT input = {0};
            input.type = INPUT_KEYBOARD;
            input.ki.wVk = VK_SHIFT;
            input.ki.dwFlags = KEYEVENTF_KEYUP;
            inputs.push_back(input);
        }
        if (ctrl) {
            INPUT input = {0};
            input.type = INPUT_KEYBOARD;
            input.ki.wVk = VK_CONTROL;
            input.ki.dwFlags = KEYEVENTF_KEYUP;
            inputs.push_back(input);
        }

        SendInput(inputs.size(), inputs.data(), sizeof(INPUT));

        std::this_thread::sleep_for(std::chrono::milliseconds(DEFAULT_DELAY_MS));

        LogSuccess("Key pressed");
        return true;
    }

    static bool PressEnter() {
        return PressKey(VK_RETURN);
    }

    static bool PressTab() {
        return PressKey(VK_TAB);
    }

    static bool PressEscape() {
        return PressKey(VK_ESCAPE);
    }
};

// ============================================================================
// UI AUTOMATION OPERATIONS
// ============================================================================
class UIAutomationController {
private:
    ComPtr<IUIAutomation> automation;

public:
    UIAutomationController() {
        HRESULT hr = CoCreateInstance(
            CLSID_CUIAutomation,
            nullptr,
            CLSCTX_INPROC_SERVER,
            IID_IUIAutomation,
            (void**)&automation
        );

        if (FAILED(hr)) {
            throw std::runtime_error("Failed to create UIAutomation");
        }
    }

    bool FindAndClickElement(int elementId, const std::string& targetText) {
        LogInfo("Finding element: " + targetText);

        try {
            ComPtr<IUIAutomationElement> root;
            if (FAILED(automation->GetRootElement(&root)) || !root) {
                LogError("Failed to get root element");
                return false;
            }

            // Use name property to find element
            std::wstring wTargetText = StringToWString(targetText);

            VARIANT vText;
            vText.vt = VT_BSTR;
            vText.bstrVal = SysAllocString(wTargetText.c_str());

            ComPtr<IUIAutomationCondition> condition;
            automation->CreatePropertyCondition(UIA_NamePropertyId, vText, &condition);

            ComPtr<IUIAutomationElement> element;
            HRESULT hr = root->FindFirst(TreeScope_Descendants, condition, &element);

            VariantClear(&vText);

            if (FAILED(hr) || !element) {
                LogError("Element not found");
                return false;
            }

            // Get bounding rectangle
            RECT rect = {0};
            if (FAILED(element->get_CurrentBoundingRectangle(&rect))) {
                LogError("Failed to get element bounds");
                return false;
            }

            // Calculate center point
            int x = rect.left + (rect.right - rect.left) / 2;
            int y = rect.top + (rect.bottom - rect.top) / 2;

            // Click at center
            return MouseController::Click(x, y);

        } catch (const std::exception& e) {
            LogError(std::string("Exception: ") + e.what());
            return false;
        }
    }

    bool ToggleCheckbox(const std::string& targetText, bool check) {
        LogInfo((check ? "Checking" : "Unchecking") + std::string(" checkbox: ") + targetText);

        try {
            ComPtr<IUIAutomationElement> root;
            if (FAILED(automation->GetRootElement(&root)) || !root) {
                return false;
            }

            std::wstring wTargetText = StringToWString(targetText);

            VARIANT vText;
            vText.vt = VT_BSTR;
            vText.bstrVal = SysAllocString(wTargetText.c_str());

            ComPtr<IUIAutomationCondition> condition;
            automation->CreatePropertyCondition(UIA_NamePropertyId, vText, &condition);

            ComPtr<IUIAutomationElement> element;
            HRESULT hr = root->FindFirst(TreeScope_Descendants, condition, &element);

            VariantClear(&vText);

            if (FAILED(hr) || !element) {
                return false;
            }

            // Try to use Toggle pattern
            ComPtr<IUnknown> patternObj;
            if (SUCCEEDED(element->GetCurrentPattern(UIA_TogglePatternId, &patternObj))) {
                ComPtr<IUIAutomationTogglePattern> togglePattern;
                if (SUCCEEDED(patternObj.As(&togglePattern))) {
                    ToggleState currentState;
                    if (SUCCEEDED(togglePattern->get_CurrentToggleState(&currentState))) {
                        bool isChecked = (currentState == ToggleState_On);

                        if (isChecked != check) {
                            togglePattern->Toggle();
                            LogSuccess("Checkbox toggled");
                            return true;
                        } else {
                            LogInfo("Checkbox already in desired state");
                            return true;
                        }
                    }
                }
            }

            // Fallback: click on element
            RECT rect = {0};
            if (SUCCEEDED(element->get_CurrentBoundingRectangle(&rect))) {
                int x = rect.left + (rect.right - rect.left) / 2;
                int y = rect.top + (rect.bottom - rect.top) / 2;
                return MouseController::Click(x, y);
            }

        } catch (const std::exception& e) {
            LogError(std::string("Exception: ") + e.what());
        }

        return false;
    }

    bool SetValue(const std::string& targetText, const std::string& value) {
        LogInfo("Setting value for: " + targetText);

        try {
            ComPtr<IUIAutomationElement> root;
            if (FAILED(automation->GetRootElement(&root)) || !root) {
                return false;
            }

            std::wstring wTargetText = StringToWString(targetText);

            VARIANT vText;
            vText.vt = VT_BSTR;
            vText.bstrVal = SysAllocString(wTargetText.c_str());

            ComPtr<IUIAutomationCondition> condition;
            automation->CreatePropertyCondition(UIA_NamePropertyId, vText, &condition);

            ComPtr<IUIAutomationElement> element;
            HRESULT hr = root->FindFirst(TreeScope_Descendants, condition, &element);

            VariantClear(&vText);

            if (FAILED(hr) || !element) {
                return false;
            }

            // Try Value pattern
            ComPtr<IUnknown> patternObj;
            if (SUCCEEDED(element->GetCurrentPattern(UIA_ValuePatternId, &patternObj))) {
                ComPtr<IUIAutomationValuePattern> valuePattern;
                if (SUCCEEDED(patternObj.As(&valuePattern))) {
                    std::wstring wValue = StringToWString(value);
                    if (SUCCEEDED(valuePattern->SetValue(wValue.c_str()))) {
                        LogSuccess("Value set via ValuePattern");
                        return true;
                    }
                }
            }

            // Fallback: click and type
            RECT rect = {0};
            if (SUCCEEDED(element->get_CurrentBoundingRectangle(&rect))) {
                int x = rect.left + (rect.right - rect.left) / 2;
                int y = rect.top + (rect.bottom - rect.top) / 2;

                MouseController::Click(x, y);
                std::this_thread::sleep_for(std::chrono::milliseconds(200));

                // Clear existing text
                KeyboardController::PressKey('A', true, false, false); // Ctrl+A
                std::this_thread::sleep_for(std::chrono::milliseconds(50));
                KeyboardController::PressKey(VK_BACK);
                std::this_thread::sleep_for(std::chrono::milliseconds(100));

                // Type new text
                KeyboardController::TypeText(value);

                LogSuccess("Value set via keyboard");
                return true;
            }

        } catch (const std::exception& e) {
            LogError(std::string("Exception: ") + e.what());
        }

        return false;
    }
};

// ============================================================================
// ACTION EXECUTOR
// ============================================================================
class ActionExecutor {
private:
    std::map<std::string, std::string> parameters;
    UIAutomationController uiController;

public:
    ActionExecutor() {
        HRESULT hr = CoInitializeEx(nullptr, COINIT_MULTITHREADED);
        if (FAILED(hr)) {
            throw std::runtime_error("Failed to initialize COM");
        }
    }

    ~ActionExecutor() {
        CoUninitialize();
    }

    void SetParameter(const std::string& key, const std::string& value) {
        parameters[key] = value;
    }

    std::string GetParameter(const std::string& key, const std::string& defaultValue = "") {
        auto it = parameters.find(key);
        return it != parameters.end() ? it->second : defaultValue;
    }

    ResultCode ExecuteAction(ActionType action, const std::string& target) {
        try {
            switch (action) {
                case ActionType::CLICK: {
                    int x = std::stoi(GetParameter("x", "0"));
                    int y = std::stoi(GetParameter("y", "0"));

                    if (x == 0 && y == 0) {
                        // Use UI Automation to find element
                        return uiController.FindAndClickElement(0, target) ?
                            ResultCode::SUCCESS : ResultCode::ELEMENT_NOT_FOUND;
                    } else {
                        return MouseController::Click(x, y) ?
                            ResultCode::SUCCESS : ResultCode::ACTION_FAILED;
                    }
                }

                case ActionType::DOUBLE_CLICK: {
                    int x = std::stoi(GetParameter("x", "0"));
                    int y = std::stoi(GetParameter("y", "0"));
                    return MouseController::DoubleClick(x, y) ?
                        ResultCode::SUCCESS : ResultCode::ACTION_FAILED;
                }

                case ActionType::RIGHT_CLICK: {
                    int x = std::stoi(GetParameter("x", "0"));
                    int y = std::stoi(GetParameter("y", "0"));
                    return MouseController::RightClick(x, y) ?
                        ResultCode::SUCCESS : ResultCode::ACTION_FAILED;
                }

                case ActionType::TYPE_TEXT: {
                    std::string text = GetParameter("text", "");
                    if (text.empty()) {
                        return ResultCode::INVALID_PARAMETERS;
                    }

                    // First, try to find and focus the element
                    int x = std::stoi(GetParameter("x", "0"));
                    int y = std::stoi(GetParameter("y", "0"));

                    if (x > 0 && y > 0) {
                        MouseController::Click(x, y);
                        std::this_thread::sleep_for(std::chrono::milliseconds(200));
                    }

                    return KeyboardController::TypeText(text) ?
                        ResultCode::SUCCESS : ResultCode::ACTION_FAILED;
                }

                case ActionType::CHECK:
                case ActionType::UNCHECK: {
                    bool check = (action == ActionType::CHECK);
                    return uiController.ToggleCheckbox(target, check) ?
                        ResultCode::SUCCESS : ResultCode::ELEMENT_NOT_FOUND;
                }

                case ActionType::SCROLL: {
                    int amount = std::stoi(GetParameter("amount", "3"));
                    if (target == "down" || target == "DOWN") {
                        amount = -amount;
                    }
                    return MouseController::Scroll(amount) ?
                        ResultCode::SUCCESS : ResultCode::ACTION_FAILED;
                }

                case ActionType::PRESS_KEY: {
                    std::string key = GetParameter("key", "");
                    WORD vkCode = 0;

                    if (key == "ENTER") vkCode = VK_RETURN;
                    else if (key == "TAB") vkCode = VK_TAB;
                    else if (key == "ESC") vkCode = VK_ESCAPE;
                    else if (key == "SPACE") vkCode = VK_SPACE;
                    else if (key.length() == 1) vkCode = VkKeyScanA(key[0]) & 0xFF;

                    if (vkCode == 0) {
                        return ResultCode::INVALID_PARAMETERS;
                    }

                    bool ctrl = GetParameter("ctrl", "false") == "true";
                    bool shift = GetParameter("shift", "false") == "true";
                    bool alt = GetParameter("alt", "false") == "true";

                    return KeyboardController::PressKey(vkCode, ctrl, shift, alt) ?
                        ResultCode::SUCCESS : ResultCode::ACTION_FAILED;
                }

                case ActionType::WAIT: {
                    int ms = std::stoi(GetParameter("ms", "1000"));
                    LogInfo("Waiting " + std::to_string(ms) + "ms");
                    std::this_thread::sleep_for(std::chrono::milliseconds(ms));
                    return ResultCode::SUCCESS;
                }

                default:
                    LogError("Unknown action type");
                    return ResultCode::INVALID_PARAMETERS;
            }

        } catch (const std::exception& e) {
            LogError(std::string("Exception during action: ") + e.what());
            return ResultCode::EXCEPTION;
        }
    }
};

// ============================================================================
// COMMAND LINE PARSING
// ============================================================================
ActionType ParseActionType(const std::string& action) {
    if (action == "click") return ActionType::CLICK;
    if (action == "doubleclick") return ActionType::DOUBLE_CLICK;
    if (action == "rightclick") return ActionType::RIGHT_CLICK;
    if (action == "type") return ActionType::TYPE_TEXT;
    if (action == "check") return ActionType::CHECK;
    if (action == "uncheck") return ActionType::UNCHECK;
    if (action == "scroll") return ActionType::SCROLL;
    if (action == "presskey") return ActionType::PRESS_KEY;
    if (action == "wait") return ActionType::WAIT;
    return ActionType::UNKNOWN;
}

// ============================================================================
// MAIN
// ============================================================================
int main(int argc, char* argv[]) {
    std::cout << "========================================\n";
    std::cout << "  C++ ACTION EXECUTOR\n";
    std::cout << "========================================\n\n";

    if (argc < 3) {
        std::cerr << "Usage: " << argv[0] << " --action <type> --target <text> [options]\n";
        std::cerr << "\nActions: click, doubleclick, rightclick, type, check, uncheck, scroll, presskey, wait\n";
        std::cerr << "\nOptions:\n";
        std::cerr << "  --x <value>      X coordinate\n";
        std::cerr << "  --y <value>      Y coordinate\n";
        std::cerr << "  --text <value>   Text to type\n";
        std::cerr << "  --amount <value> Scroll amount\n";
        std::cerr << "  --key <value>    Key to press\n";
        std::cerr << "  --ms <value>     Wait duration\n";
        return static_cast<int>(ResultCode::INVALID_PARAMETERS);
    }

    try {
        ActionExecutor executor;

        std::string action;
        std::string target;

        // Parse command line arguments
        for (int i = 1; i < argc; i++) {
            std::string arg = argv[i];

            if (arg == "--action" && i + 1 < argc) {
                action = argv[++i];
            } else if (arg == "--target" && i + 1 < argc) {
                target = argv[++i];
            } else if (arg.substr(0, 2) == "--" && i + 1 < argc) {
                std::string key = arg.substr(2);
                std::string value = argv[++i];
                executor.SetParameter(key, value);
            }
        }

        if (action.empty()) {
            LogError("No action specified");
            return static_cast<int>(ResultCode::INVALID_PARAMETERS);
        }

        ActionType actionType = ParseActionType(action);
        if (actionType == ActionType::UNKNOWN) {
            LogError("Unknown action: " + action);
            return static_cast<int>(ResultCode::INVALID_PARAMETERS);
        }

        LogInfo("Executing action: " + action);
        if (!target.empty()) {
            LogInfo("Target: " + target);
        }

        auto startTime = std::chrono::high_resolution_clock::now();

        ResultCode result = executor.ExecuteAction(actionType, target);

        auto endTime = std::chrono::high_resolution_clock::now();
        auto duration = std::chrono::duration_cast<std::chrono::milliseconds>(endTime - startTime);

        std::cout << "\n========================================\n";
        std::cout << "  RESULT\n";
        std::cout << "========================================\n";
        std::cout << "Status: " << (result == ResultCode::SUCCESS ? "SUCCESS" : "FAILED") << "\n";
        std::cout << "Duration: " << duration.count() << " ms\n";
        std::cout << "========================================\n";

        return static_cast<int>(result);

    } catch (const std::exception& e) {
        LogError(std::string("Fatal error: ") + e.what());
        return static_cast<int>(ResultCode::EXCEPTION);
    }
}