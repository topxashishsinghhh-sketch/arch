package com.arch.platform

import com.arch.accessibility.*
import com.sun.jna.*
import com.sun.jna.platform.win32.*
import com.sun.jna.platform.win32.COM.*
import com.sun.jna.platform.win32.Guid.*
import com.sun.jna.platform.win32.OaIdl.*
import com.sun.jna.platform.win32.OleAuto.*
import com.sun.jna.platform.win32.Variant.*
import com.sun.jna.platform.win32.WinDef.*
import com.sun.jna.platform.win32.WinNT.*
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicReference

/**
 * Windows Accessibility Provider using UI Automation (UIA)
 * Requires: UIAutomationClient.dll, UIAutomationTypes.dll
 * Uses JNA with COM interop for UIA
 */

actual class WindowsAccessibilityProvider(actualConfig: AccessibilityConfig) : BaseAccessibilityProvider(actualConfig) {
    
    private var uiaAutomation: IUIAutomation? = null
    private var targetElement: IUIAutomationElement? = null
    private var elementCache = mutableListOf<AccessibilityElement>()
    
    // UIA Property IDs
    private val UIA_ControlTypePropertyId = 30003
    private val UIA_NamePropertyId = 30005
    private val UIA_ValueValuePropertyId = 30045
    private val UIA_IsEnabledPropertyId = 30010
    private val UIA_IsKeyboardFocusablePropertyId = 30009
    private val UIA_BoundingRectanglePropertyId = 30001
    private val UIA_ClassNamePropertyId = 30012
    private val UIA_AutomationIdPropertyId = 30011
    
    // UIA Control Type IDs
    private val UIA_ButtonControlTypeId = 50000
    private val UIA_EditControlTypeId = 50004
    private val UIA_HyperlinkControlTypeId = 50005
    private val UIA_TextControlTypeId = 50020
    private val UIA_CheckBoxControlTypeId = 50002
    private val UIA_ComboBoxControlTypeId = 50003
    private val UIA_ListItemControlTypeId = 50007
    private val UIA_MenuItemControlTypeId = 50009
    private val UIA_TabItemControlTypeId = 50011
    private val UIA_TreeItemControlTypeId = 50012
    private val UIA_CustomControlTypeId = 50025
    private val UIA_WindowControlTypeId = 50032
    private val UIA_PaneControlTypeId = 50033
    private val UIA_DocumentControlTypeId = 50024
    
    // UIA Pattern IDs
    private val UIA_InvokePatternId = 10000
    private val UIA_ValuePatternId = 10002
    private val UIA_TextPatternId = 10014
    private val UIA_ScrollPatternId = 10004
    private val UIA_ExpandCollapsePatternId = 10005
    private val UIA_SelectionItemPatternId = 10006
    private val UIA_TogglePatternId = 10010
    
    override suspend fun initialize(config: AccessibilityConfig): Result<Unit> {
        state.value = ProviderState.INITIALIZING
        
        return try {
            // Initialize UI Automation
            val cuia = CUIAutomation()
            uiaAutomation = cuia.QueryInterface(IUIAutomation::class.java)
            
            if (uiaAutomation == null) {
                throw Exception("Failed to create UI Automation instance")
            }
            
            // Find target app if specified
            if (config.targetApp != null && config.targetApp!.isNotBlank()) {
                val found = findTargetApp(config.targetApp!!)
                if (!found) {
                    state.value = ProviderState.ERROR
                    return Result.failure(Exception("Target app not found: ${config.targetApp}"))
                }
            }
            
            // Initial element refresh
            refreshElements()
            
            state.value = ProviderState.READY
            Result.success(Unit)
        } catch (e: Exception) {
            state.value = ProviderState.ERROR
            Result.failure(e)
        }
    }
    
    private fun findTargetApp(target: String): Boolean {
        // Try to find by process name, window title, or class name
        val condition = uiaAutomation!!.CreatePropertyCondition(
            UIA_NamePropertyId,
            Variant(VARIANT(target))
        )
        
        val desktop = uiaAutomation!!.GetRootElement()
        val element = desktop.FindFirst(TreeScope.TreeScope_Descendants, condition)
        
        if (element != null) {
            targetElement = element
            return true
        }
        
        // Try by process name
        val processes = getProcessesByName(target)
        if (processes.isNotEmpty()) {
            val pid = processes[0]
            val pidCondition = uiaAutomation!!.CreatePropertyCondition(
                30015, // UIA_ProcessIdPropertyId
                Variant(VARIANT(pid.toLong()))
            )
            val pidElement = desktop.FindFirst(TreeScope.TreeScope_Descendants, pidCondition)
            if (pidElement != null) {
                targetElement = pidElement
                return true
            }
        }
        
        return false
    }
    
    private fun getProcessesByName(name: String): List<Int> {
        val result = mutableListOf<Int>()
        val snapshot = Kernel32.INSTANCE.CreateToolhelp32Snapshot(0x00000002, 0) // TH32CS_SNAPPROCESS
        if (snapshot == WinBase.INVALID_HANDLE_VALUE) return result
        
        try {
            val pe32 = PROCESSENTRY32()
            pe32.dwSize = pe32.size()
            var hasNext = Kernel32.INSTANCE.Process32First(snapshot, pe32)
            while (hasNext) {
                val processName = pe32.szExeFile.toString()
                if (processName.equals(name, ignoreCase = true) || 
                    processName.contains(name, ignoreCase = true)) {
                    result.add(pe32.th32ProcessID.toInt())
                }
                hasNext = Kernel32.INSTANCE.Process32Next(snapshot, pe32)
            }
        } finally {
            Kernel32.INSTANCE.CloseHandle(snapshot)
        }
        return result
    }
    
    override suspend fun shutdown(): Result<Unit> {
        uiaAutomation = null
        targetElement = null
        elementCache.clear()
        updateElementTable(emptyList())
        state.value = ProviderState.UNINITIALIZED
        Result.success(Unit)
    }
    
    override suspend fun refreshElements(): Result<List<AccessibilityElement>> {
        state.value = ProviderState.REFRESHING
        
        return try {
            val root = targetElement ?: uiaAutomation!!.GetRootElement()
            val elements = mutableListOf<AccessibilityElement>()
            var idCounter = 0
            
            // Walk the element tree
            walkElementTree(root, elements, idCounter)
            
            updateElementTable(elements)
            elementCache = elements
            
            state.value = ProviderState.READY
            Result.success(elements)
        } catch (e: Exception) {
            state.value = ProviderState.ERROR
            Result.failure(e)
        }
    }
    
    private fun walkElementTree(
        element: IUIAutomationElement,
        elements: MutableList<AccessibilityElement>,
        idCounter: AtomicReference<Int>
    ) {
        try {
            val role = getControlTypeName(element)
            val name = getProperty(element, UIA_NamePropertyId)?.toString() ?: ""
            val value = getProperty(element, UIA_ValueValuePropertyId)?.toString()
            val enabled = (getProperty(element, UIA_IsEnabledPropertyId) as? Boolean) ?: true
            val rect = getBoundingRectangle(element)
            
            // Only add interactive elements
            if (isInteractiveElement(role) && rect.width > 0 && rect.height > 0) {
                idCounter.set(idCounter.get() + 1)
                elements.add(AccessibilityElement(
                    id = idCounter.get(),
                    role = role,
                    title = name,
                    value = value,
                    enabled = enabled,
                    bounds = Rect(
                        rect.left, rect.top,
                        rect.right - rect.left,
                        rect.bottom - rect.top
                    )
                ))
            }
            
            // Recurse children
            val treeWalker = uiaAutomation!!.ControlViewWalker
            var child = treeWalker.GetFirstChildElement(element)
            while (child != null) {
                walkElementTree(child, elements, idCounter)
                child = treeWalker.GetNextSiblingElement(child)
            }
        } catch (e: Exception) {
            // Skip problematic elements
        }
    }
    
    private fun isInteractiveElement(role: String): Boolean {
        return role in setOf(
            "button", "edit", "hyperlink", "checkbox", "combobox",
            "listitem", "menuitem", "tabitem", "treeitem", "window", "pane"
        )
    }
    
    private fun getControlTypeName(element: IUIAutomationElement): String {
        val controlType = getProperty(element, UIA_ControlTypePropertyId) as? Int ?: 0
        return when (controlType) {
            UIA_ButtonControlTypeId -> "button"
            UIA_EditControlTypeId -> "edit"
            UIA_HyperlinkControlTypeId -> "hyperlink"
            UIA_CheckBoxControlTypeId -> "checkbox"
            UIA_ComboBoxControlTypeId -> "combobox"
            UIA_ListItemControlTypeId -> "listitem"
            UIA_MenuItemControlTypeId -> "menuitem"
            UIA_TabItemControlTypeId -> "tabitem"
            UIA_TreeItemControlTypeId -> "treeitem"
            UIA_WindowControlTypeId -> "window"
            UIA_PaneControlTypeId -> "pane"
            UIA_DocumentControlTypeId -> "document"
            else -> "custom"
        }
    }
    
    private fun getProperty(element: IUIAutomationElement, propertyId: Int): Any? {
        try {
            val variant = VARIANT()
            element.GetCurrentPropertyValue(propertyId, variant.pointer())
            return variantToAny(variant)
        } catch (e: Exception) {
            return null
        }
    }
    
    private fun getBoundingRectangle(element: IUIAutomationElement): Rect {
        try {
            val rect = RECT()
            element.GetCurrentPropertyValue(UIA_BoundingRectanglePropertyId, rect.pointer())
            return Rect(rect.left, rect.top, rect.right - rect.left, rect.bottom - rect.top)
        } catch (e: Exception) {
            return Rect(0, 0, 0, 0)
        }
    }
    
    private fun variantToAny(variant: VARIANT): Any? {
        val vt = variant.vt
        return when (vt) {
            Variant.VT_BSTR -> variant.bstrVal?.toString()
            Variant.VT_I4, Variant.VT_UI4 -> variant.intVal
            Variant.VT_I8, Variant.VT_UI8 -> variant.longVal
            Variant.VT_R4 -> variant.fltVal
            Variant.VT_R8 -> variant.dblVal
            Variant.VT_BOOL -> variant.boolVal != 0
            Variant.VT_EMPTY, Variant.VT_NULL -> null
            else -> variant.toString()
        }
    }
    
    override suspend fun pressElement(element: AccessibilityElement): Result<Unit> {
        return try {
            val uiaElement = findElementById(element.id)
            if (uiaElement == null) return Result.failure(Exception("Element not found: ${element.id}"))
            
            // Try InvokePattern (click/activate)
            val invokePattern = uiaElement.GetCurrentPattern(UIA_InvokePatternId)
            if (invokePattern != null) {
                val invoke = invokePattern.QueryInterface(IUIAutomationInvokePattern::class.java)
                invoke.Invoke()
                return Result.success(Unit)
            }
            
            // Try SelectionItemPattern (for list items)
            val selectionPattern = uiaElement.GetCurrentPattern(UIA_SelectionItemPatternId)
            if (selectionPattern != null) {
                val selection = selectionPattern.QueryInterface(IUIAutomationSelectionItemPattern::class.java)
                selection.Select()
                return Result.success(Unit)
            }
            
            // Try TogglePattern (for checkboxes)
            val togglePattern = uiaElement.GetCurrentPattern(UIA_TogglePatternId)
            if (togglePattern != null) {
                val toggle = togglePattern.QueryInterface(IUIAutomationTogglePattern::class.java)
                toggle.Toggle()
                return Result.success(Unit)
            }
            
            // Fallback: ExpandCollapsePattern
            val expandPattern = uiaElement.GetCurrentPattern(UIA_ExpandCollapsePatternId)
            if (expandPattern != null) {
                val expand = expandPattern.QueryInterface(IUIAutomationExpandCollapsePattern::class.java)
                expand.Expand()
                return Result.success(Unit)
            }
            
            Result.failure(Exception("No invokable pattern found for element"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    override suspend fun focusElement(element: AccessibilityElement): Result<Unit> {
        return try {
            val uiaElement = findElementById(element.id)
            if (uiaElement == null) return Result.failure(Exception("Element not found: ${element.id}"))
            
            // Set focus
            uiaElement.SetFocus()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    override suspend fun typeIntoElement(element: AccessibilityElement, text: String): Result<Unit> {
        return try {
            val uiaElement = findElementById(element.id)
            if (uiaElement == null) return Result.failure(Exception("Element not found: ${element.id}"))
            
            // Try ValuePattern (for edit controls)
            val valuePattern = uiaElement.GetCurrentPattern(UIA_ValuePatternId)
            if (valuePattern != null) {
                val value = valuePattern.QueryInterface(IUIAutomationValuePattern::class.java)
                value.SetValue(text)
                return Result.success(Unit)
            }
            
            // Try TextPattern (for rich text)
            val textPattern = uiaElement.GetCurrentPattern(UIA_TextPatternId)
            if (textPattern != null) {
                val text = textPattern.QueryInterface(IUIAutomationTextPattern::class.java)
                val range = text.DocumentRange
                range.SetText(text)
                return Result.success(Unit)
            }
            
            Result.failure(Exception("Element does not support text input"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    override suspend fun getElementValue(element: AccessibilityElement): Result<String> {
        return try {
            val uiaElement = findElementById(element.id)
            if (uiaElement == null) return Result.failure(Exception("Element not found: ${element.id}"))
            
            val value = getProperty(uiaElement, UIA_ValueValuePropertyId)?.toString() ?: ""
            Result.success(value)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    override suspend fun isTargetAvailable(): Result<Boolean> {
        return if (targetElement != null) {
            try {
                // Check if element is still valid
                val _ = targetElement!!.CurrentProcessId
                Result.success(true)
            } catch (e: Exception) {
                Result.success(false)
            }
        } else {
            Result.success(true) // No specific target = check root
        }
    }
    
    private fun findElementById(id: Int): IUIAutomationElement? {
        return elementCache.find { it.id == id }?.let { _ ->
            // In a real implementation, we'd store the UIA element reference
            // For now, re-find by walking tree
            findElementByIdRecursive(uiaAutomation!!.GetRootElement(), id)
        }
    }
    
    private fun findElementByIdRecursive(element: IUIAutomationElement, targetId: Int): IUIAutomationElement? {
        // This is a simplified version - in production you'd cache UIA elements
        var currentId = 0
        return walkFindElement(element, targetId, AtomicReference(currentId))
    }
    
    private fun walkFindElement(element: IUIAutomationElement, targetId: Int, idCounter: AtomicReference<Int>): IUIAutomationElement? {
        if (isInteractiveElement(getControlTypeName(element))) {
            idCounter.set(idCounter.get() + 1)
            if (idCounter.get() == targetId) {
                return element
            }
        }
        
        val treeWalker = uiaAutomation!!.ControlViewWalker
        var child = treeWalker.GetFirstChildElement(element)
        while (child != null) {
            val found = walkFindElement(child, targetId, idCounter)
            if (found != null) return found
            child = treeWalker.GetNextSiblingElement(child)
        }
        return null
    }
    
    companion object {
        actual fun isSupported(): Boolean = true
    }
}

// ============================================================================
// JNA COM INTERFACES FOR UI AUTOMATION
// ============================================================================

interface IUIAutomation : IUnknown {
    fun GetRootElement(): IUIAutomationElement
    fun GetFocusedElement(): IUIAutomationElement
    fun CreatePropertyCondition(propertyId: Int, value: VARIANT): IUIAutomationCondition
    fun CreateAndCondition(conditions: IUIAutomationConditionArray): IUIAutomationCondition
    fun CreateOrCondition(conditions: IUIAutomationConditionArray): IUIAutomationCondition
    fun CreateNotCondition(condition: IUIAutomationCondition): IUIAutomationCondition
    val ControlViewWalker: IUIAutomationTreeWalker
    val ContentViewWalker: IUIAutomationTreeWalker
}

interface IUIAutomationElement : IUnknown {
    fun SetFocus(): HRESULT
    fun GetCurrentPropertyValue(propertyId: Int, outValue: Pointer): HRESULT
    fun GetCurrentPattern(patternId: Int): IUnknown?
    fun GetCachedPropertyValue(propertyId: Int, outValue: Pointer): HRESULT
    fun GetCachedPattern(patternId: Int): IUnknown?
    val CurrentProcessId: Int
    val CurrentControlType: Int
    val CurrentName: BSTR
    val CurrentClassName: BSTR
    val CurrentAutomationId: BSTR
    val CurrentBoundingRectangle: RECT
    val CurrentIsEnabled: Boolean
    val CurrentIsKeyboardFocusable: Boolean
}

interface IUIAutomationCondition : IUnknown
interface IUIAutomationConditionArray : IUnknown
interface IUIAutomationTreeWalker : IUnknown {
    fun GetFirstChildElement(element: IUIAutomationElement): IUIAutomationElement?
    fun GetNextSiblingElement(element: IUIAutomationElement): IUIAutomationElement?
    fun GetParentElement(element: IUIAutomationElement): IUIAutomationElement?
}

interface IUIAutomationInvokePattern : IUnknown {
    fun Invoke(): HRESULT
}

interface IUIAutomationValuePattern : IUnknown {
    fun SetValue(value: BSTR): HRESULT
    val CurrentValue: BSTR
    val CurrentIsReadOnly: Boolean
}

interface IUIAutomationTextPattern : IUnknown {
    val DocumentRange: IUIAutomationTextRange
}

interface IUIAutomationTextRange : IUnknown {
    fun SetText(text: BSTR): HRESULT
    fun GetText(maxLength: Int): BSTR
}

interface IUIAutomationSelectionItemPattern : IUnknown {
    fun Select(): HRESULT
    fun AddToSelection(): HRESULT
    fun RemoveFromSelection(): HRESULT
    val CurrentIsSelected: Boolean
}

interface IUIAutomationTogglePattern : IUnknown {
    fun Toggle(): HRESULT
    val CurrentToggleState: Int
}

interface IUIAutomationExpandCollapsePattern : IUnknown {
    fun Expand(): HRESULT
    fun Collapse(): HRESULT
    val CurrentExpandCollapseState: Int
}

// CUIAutomation class factory
class CUIAutomation : ComObject() {
    init {
        clsid = CLSID_CUIAutomation
    }
}

// CLSID for CUIAutomation
object CLSID_CUIAutomation : GUID("FF48DBA4-60EF-4202-AA05-6D4A7A3E6E6F")