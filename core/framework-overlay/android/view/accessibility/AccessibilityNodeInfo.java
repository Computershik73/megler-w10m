// Overlay of core/framework/gen-src/android/view/accessibility/AccessibilityNodeInfo.java (tools/build-framework.sh).
// It differs in AccessibilityAction and in a node's actions. The stub's AccessibilityAction had its ACTION_* constants
// null and kept neither id nor label, so an app that reads a standard action's id as its class is made -- AndroidX's
// and React Native's tables of actions, Discord Phoenix's com.discord.nativeapp.modules.vf.<clinit> -- ended on a
// NullPointerException. Here the standard actions are Android's: the bit actions by their AccessibilityNodeInfo.ACTION_*
// value, the others by their android.R.id, in Android's order (sStandardActions, mSerializationFlag); an action is
// equal to another of its id, as Android's; and a node keeps the actions it is given (addAction, removeAction,
// getActionList, getActions). Everything else is the stub's, unchanged.
package android.view.accessibility;

@SuppressWarnings({"unchecked", "rawtypes", "deprecation"})
public class AccessibilityNodeInfo implements android.os.Parcelable {
    private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
    /** Android's mask of an action id that is not one standard action's bit (AccessibilityNodeInfo.ACTION_TYPE_MASK). */
    private static final int ACTION_TYPE_MASK = 0xFF000000;
    private final java.util.ArrayList<AccessibilityAction> mActions = new java.util.ArrayList<>();
    public static final int ACTION_ACCESSIBILITY_FOCUS = 64;
    public static final java.lang.String ACTION_ARGUMENT_ACCESSIBLE_CLICKABLE_SPAN = "android.view.accessibility.action.ACTION_ARGUMENT_ACCESSIBLE_CLICKABLE_SPAN";
    public static final java.lang.String ACTION_ARGUMENT_COLUMN_INT = "android.view.accessibility.action.ARGUMENT_COLUMN_INT";
    public static final java.lang.String ACTION_ARGUMENT_DIRECTION_INT = "android.view.accessibility.action.ARGUMENT_DIRECTION_INT";
    public static final java.lang.String ACTION_ARGUMENT_EXTEND_SELECTION_BOOLEAN = "ACTION_ARGUMENT_EXTEND_SELECTION_BOOLEAN";
    public static final java.lang.String ACTION_ARGUMENT_HTML_ELEMENT_STRING = "ACTION_ARGUMENT_HTML_ELEMENT_STRING";
    public static final java.lang.String ACTION_ARGUMENT_MOVEMENT_GRANULARITY_INT = "ACTION_ARGUMENT_MOVEMENT_GRANULARITY_INT";
    public static final java.lang.String ACTION_ARGUMENT_MOVE_WINDOW_X = "ACTION_ARGUMENT_MOVE_WINDOW_X";
    public static final java.lang.String ACTION_ARGUMENT_MOVE_WINDOW_Y = "ACTION_ARGUMENT_MOVE_WINDOW_Y";
    public static final java.lang.String ACTION_ARGUMENT_PRESS_AND_HOLD_DURATION_MILLIS_INT = "android.view.accessibility.action.ARGUMENT_PRESS_AND_HOLD_DURATION_MILLIS_INT";
    public static final java.lang.String ACTION_ARGUMENT_PROGRESS_VALUE = "android.view.accessibility.action.ARGUMENT_PROGRESS_VALUE";
    public static final java.lang.String ACTION_ARGUMENT_ROW_INT = "android.view.accessibility.action.ARGUMENT_ROW_INT";
    public static final java.lang.String ACTION_ARGUMENT_SCROLL_AMOUNT_FLOAT = "android.view.accessibility.action.ARGUMENT_SCROLL_AMOUNT_FLOAT";
    public static final java.lang.String ACTION_ARGUMENT_SELECTION_END_INT = "ACTION_ARGUMENT_SELECTION_END_INT";
    public static final java.lang.String ACTION_ARGUMENT_SELECTION_PARCELABLE = "android.view.accessibility.action.ARGUMENT_SELECTION_PARCELABLE";
    public static final java.lang.String ACTION_ARGUMENT_SELECTION_START_INT = "ACTION_ARGUMENT_SELECTION_START_INT";
    public static final java.lang.String ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE = "ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE";
    public static final int ACTION_CLEAR_ACCESSIBILITY_FOCUS = 128;
    public static final int ACTION_CLEAR_FOCUS = 2;
    public static final int ACTION_CLEAR_SELECTION = 8;
    public static final int ACTION_CLICK = 16;
    public static final int ACTION_COLLAPSE = 524288;
    public static final int ACTION_COPY = 16384;
    public static final int ACTION_CUT = 65536;
    public static final int ACTION_DISMISS = 1048576;
    public static final int ACTION_EXPAND = 262144;
    public static final int ACTION_FOCUS = 1;
    public static final int ACTION_LONG_CLICK = 32;
    public static final int ACTION_NEXT_AT_MOVEMENT_GRANULARITY = 256;
    public static final int ACTION_NEXT_HTML_ELEMENT = 1024;
    public static final int ACTION_PASTE = 32768;
    public static final int ACTION_PREVIOUS_AT_MOVEMENT_GRANULARITY = 512;
    public static final int ACTION_PREVIOUS_HTML_ELEMENT = 2048;
    public static final int ACTION_SCROLL_BACKWARD = 8192;
    public static final int ACTION_SCROLL_FORWARD = 4096;
    public static final int ACTION_SELECT = 4;
    public static final int ACTION_SET_SELECTION = 131072;
    public static final int ACTION_SET_TEXT = 2097152;
    public static final int CHECKED_STATE_FALSE = 0;
    public static final int CHECKED_STATE_PARTIAL = 2;
    public static final int CHECKED_STATE_TRUE = 1;
    public static final android.os.Parcelable.Creator CREATOR = megler.Parcels.kept(android.view.accessibility.AccessibilityNodeInfo.class);
    public static final int EXPANDED_STATE_COLLAPSED = 1;
    public static final int EXPANDED_STATE_FULL = 3;
    public static final int EXPANDED_STATE_PARTIAL = 2;
    public static final int EXPANDED_STATE_UNDEFINED = 0;
    public static final java.lang.String EXTRA_DATA_RENDERING_INFO_KEY = "android.view.accessibility.extra.DATA_RENDERING_INFO_KEY";
    public static final java.lang.String EXTRA_DATA_REQUESTED_KEY = "android.view.accessibility.AccessibilityNodeInfo.extra_data_requested";
    public static final java.lang.String EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_LENGTH = "android.view.accessibility.extra.DATA_TEXT_CHARACTER_LOCATION_ARG_LENGTH";
    public static final int EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_MAX_LENGTH = 20000;
    public static final java.lang.String EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_START_INDEX = "android.view.accessibility.extra.DATA_TEXT_CHARACTER_LOCATION_ARG_START_INDEX";
    public static final java.lang.String EXTRA_DATA_TEXT_CHARACTER_LOCATION_IN_WINDOW_KEY = "android.view.accessibility.extra.DATA_TEXT_CHARACTER_LOCATION_IN_WINDOW_KEY";
    public static final java.lang.String EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY = "android.view.accessibility.extra.DATA_TEXT_CHARACTER_LOCATION_KEY";
    public static final int FLAG_PREFETCH_ANCESTORS = 1;
    public static final int FLAG_PREFETCH_DESCENDANTS_BREADTH_FIRST = 16;
    public static final int FLAG_PREFETCH_DESCENDANTS_DEPTH_FIRST = 8;
    public static final int FLAG_PREFETCH_DESCENDANTS_HYBRID = 4;
    public static final int FLAG_PREFETCH_DESCENDANTS_MASK = 28;
    public static final int FLAG_PREFETCH_MASK = 63;
    public static final int FLAG_PREFETCH_SIBLINGS = 2;
    public static final int FLAG_PREFETCH_UNINTERRUPTIBLE = 32;
    public static final int FLAG_REPORT_MASK = 896;
    public static final int FLAG_SERVICE_IS_ACCESSIBILITY_TOOL = 512;
    public static final int FLAG_SERVICE_REQUESTS_INCLUDE_NOT_IMPORTANT_VIEWS = 128;
    public static final int FLAG_SERVICE_REQUESTS_REPORT_VIEW_IDS = 256;
    public static final int FOCUS_ACCESSIBILITY = 2;
    public static final int FOCUS_INPUT = 1;
    public static final int LAST_LEGACY_STANDARD_ACTION = 2097152;
    public static final int LEASHED_ITEM_ID = 2147483645;
    public static final long LEASHED_NODE_ID = 0L;
    public static final int MAX_NUMBER_OF_PREFETCHED_NODES = 50;
    public static final int MOVEMENT_GRANULARITY_CHARACTER = 1;
    public static final int MOVEMENT_GRANULARITY_LINE = 4;
    public static final int MOVEMENT_GRANULARITY_PAGE = 16;
    public static final int MOVEMENT_GRANULARITY_PARAGRAPH = 8;
    public static final int MOVEMENT_GRANULARITY_WORD = 2;
    public static final int ROOT_ITEM_ID = 2147483646;
    public static final long ROOT_NODE_ID = 0L;
    public static final int UNDEFINED_CONNECTION_ID = -1;
    public static final int UNDEFINED_ITEM_ID = 2147483647;
    public static final long UNDEFINED_NODE_ID = 0L;
    public static final int UNDEFINED_SELECTION_INDEX = -1;
    public AccessibilityNodeInfo() {}
    public AccessibilityNodeInfo(android.view.View p0) {}
    public AccessibilityNodeInfo(android.view.View p0, int p1) {}
    public AccessibilityNodeInfo(android.view.accessibility.AccessibilityNodeInfo p0) {}
    public static int getAccessibilityViewId(long p0) { return 0; }
    public static int getVirtualDescendantId(long p0) { return 0; }
    public static java.lang.String idToString(long p0) { return null; }
    public static long makeNodeId(int p0, int p1) { return 0L; }
    public static android.view.accessibility.AccessibilityNodeInfo obtain() { return new AccessibilityNodeInfo(); }
    public static android.view.accessibility.AccessibilityNodeInfo obtain(android.view.View p0) { return new AccessibilityNodeInfo(); }
    public static android.view.accessibility.AccessibilityNodeInfo obtain(android.view.View p0, int p1) { return new AccessibilityNodeInfo(); }
    public static android.view.accessibility.AccessibilityNodeInfo obtain(android.view.accessibility.AccessibilityNodeInfo p0) { return new AccessibilityNodeInfo(); }
    public void addAction(int actions) {
        if ((actions & ACTION_TYPE_MASK) != 0) throw new IllegalArgumentException("Action is not a combination of the standard actions: " + actions);
        for (int bits = actions; bits != 0; bits &= bits - 1) {
            AccessibilityAction a = standardAction(Integer.lowestOneBit(bits));
            if (a != null) addAction(a);
        }
    }
    private static AccessibilityAction standardAction(int id) {
        for (AccessibilityAction a : AccessibilityAction.sStandardActions) if (a.getId() == id) return a;
        return null;
    }
    public void addAction(AccessibilityAction action) {
        if (action == null) return;
        mActions.remove(action);
        mActions.add(action);
    }
    public void addChild(android.os.IBinder p0) {}
    public void addChild(android.view.View p0) {}
    public void addChild(android.view.View p0, int p1) {}
    public void addChildUnchecked(android.view.View p0) {}
    public void addLabeledBy(android.view.View p0) {}
    public void addLabeledBy(android.view.View p0, int p1) {}
    public boolean canOpenPopup() { return false; }
    public int describeContents() { return 0; }
    protected void enforceNotSealed() {}
    protected void enforceSealed() {}
    public java.util.List findAccessibilityNodeInfosByText(java.lang.String p0) { return new java.util.ArrayList(); }
    public java.util.List findAccessibilityNodeInfosByViewId(java.lang.String p0) { return new java.util.ArrayList(); }
    public android.view.accessibility.AccessibilityNodeInfo findFocus(int p0) { return this; }
    public android.view.accessibility.AccessibilityNodeInfo focusSearch(int p0) { return this; }
    public java.util.List getActionList() { return java.util.Collections.unmodifiableList(mActions); }
    public int getActions() {
        int mask = 0;
        for (AccessibilityAction a : mActions) if (a.getId() > 0 && Integer.bitCount(a.getId()) == 1 && (a.getId() & ACTION_TYPE_MASK) == 0) mask |= a.getId();
        return mask;
    }
    public java.util.List getAvailableExtraData() { return (meglerProps.get("AvailableExtraData") != null ? (java.util.List) meglerProps.get("AvailableExtraData") : new java.util.ArrayList()); }
    public void getBoundsInParent(android.graphics.Rect p0) {}
    public android.graphics.Rect getBoundsInScreen() { return (android.graphics.Rect) meglerProps.get("BoundsInScreen"); }
    public void getBoundsInScreen(android.graphics.Rect p0) {}
    public android.graphics.Rect getBoundsInWindow() { return (android.graphics.Rect) meglerProps.get("BoundsInWindow"); }
    public void getBoundsInWindow(android.graphics.Rect p0) {}
    public int getChecked() { return (meglerProps.get("Checked") instanceof Integer ? (Integer) meglerProps.get("Checked") : 0); }
    public android.view.accessibility.AccessibilityNodeInfo getChild(int p0) { return this; }
    public android.view.accessibility.AccessibilityNodeInfo getChild(int p0, int p1) { return this; }
    public int getChildCount() { return (meglerProps.get("ChildCount") instanceof Integer ? (Integer) meglerProps.get("ChildCount") : 0); }
    public long getChildId(int p0) { return 0L; }
    public android.util.LongArray getChildNodeIds() { return (android.util.LongArray) meglerProps.get("ChildNodeIds"); }
    public java.lang.CharSequence getClassName() { return (java.lang.CharSequence) meglerProps.get("ClassName"); }
    public android.view.accessibility.AccessibilityNodeInfo.CollectionInfo getCollectionInfo() { return (android.view.accessibility.AccessibilityNodeInfo.CollectionInfo) meglerProps.get("CollectionInfo"); }
    public android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo getCollectionItemInfo() { return (android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo) meglerProps.get("CollectionItemInfo"); }
    public int getConnectionId() { return (meglerProps.get("ConnectionId") instanceof Integer ? (Integer) meglerProps.get("ConnectionId") : 0); }
    public java.lang.CharSequence getContainerTitle() { return (java.lang.CharSequence) meglerProps.get("ContainerTitle"); }
    public java.lang.CharSequence getContentDescription() { return (java.lang.CharSequence) meglerProps.get("ContentDescription"); }
    public int getDrawingOrder() { return (meglerProps.get("DrawingOrder") instanceof Integer ? (Integer) meglerProps.get("DrawingOrder") : 0); }
    public java.lang.CharSequence getError() { return (java.lang.CharSequence) meglerProps.get("Error"); }
    public int getExpandedState() { return (meglerProps.get("ExpandedState") instanceof Integer ? (Integer) meglerProps.get("ExpandedState") : 0); }
    public android.view.accessibility.AccessibilityNodeInfo.ExtraRenderingInfo getExtraRenderingInfo() { return (android.view.accessibility.AccessibilityNodeInfo.ExtraRenderingInfo) meglerProps.get("ExtraRenderingInfo"); }
    public android.os.Bundle getExtras() { return (android.os.Bundle) meglerProps.get("Extras"); }
    public java.lang.CharSequence getHintText() { return (java.lang.CharSequence) meglerProps.get("HintText"); }
    public int getInputType() { return (meglerProps.get("InputType") instanceof Integer ? (Integer) meglerProps.get("InputType") : 0); }
    public android.view.accessibility.AccessibilityNodeInfo getLabelFor() { return (android.view.accessibility.AccessibilityNodeInfo) meglerProps.get("LabelFor"); }
    public android.view.accessibility.AccessibilityNodeInfo getLabeledBy() { return (android.view.accessibility.AccessibilityNodeInfo) meglerProps.get("LabeledBy"); }
    public java.util.List getLabeledByList() { return (meglerProps.get("LabeledByList") != null ? (java.util.List) meglerProps.get("LabeledByList") : new java.util.ArrayList()); }
    public android.os.IBinder getLeashedParent() { return (android.os.IBinder) meglerProps.get("LeashedParent"); }
    public long getLeashedParentNodeId() { return (meglerProps.get("LeashedParentNodeId") instanceof Long ? (Long) meglerProps.get("LeashedParentNodeId") : 0L); }
    public int getLiveRegion() { return (meglerProps.get("LiveRegion") instanceof Integer ? (Integer) meglerProps.get("LiveRegion") : 0); }
    public int getMaxTextLength() { return (meglerProps.get("MaxTextLength") instanceof Integer ? (Integer) meglerProps.get("MaxTextLength") : 0); }
    public java.time.Duration getMinDurationBetweenContentChanges() { return (java.time.Duration) meglerProps.get("MinDurationBetweenContentChanges"); }
    public int getMovementGranularities() { return (meglerProps.get("MovementGranularities") instanceof Integer ? (Integer) meglerProps.get("MovementGranularities") : 0); }
    public java.lang.CharSequence getOriginalText() { return (java.lang.CharSequence) meglerProps.get("OriginalText"); }
    public java.lang.CharSequence getPackageName() { return (java.lang.CharSequence) meglerProps.get("PackageName"); }
    public java.lang.CharSequence getPaneTitle() { return (java.lang.CharSequence) meglerProps.get("PaneTitle"); }
    public android.view.accessibility.AccessibilityNodeInfo getParent() { return (android.view.accessibility.AccessibilityNodeInfo) meglerProps.get("Parent"); }
    public android.view.accessibility.AccessibilityNodeInfo getParent(int p0) { return this; }
    public long getParentNodeId() { return (meglerProps.get("ParentNodeId") instanceof Long ? (Long) meglerProps.get("ParentNodeId") : 0L); }
    public android.view.accessibility.AccessibilityNodeInfo.RangeInfo getRangeInfo() { return (android.view.accessibility.AccessibilityNodeInfo.RangeInfo) meglerProps.get("RangeInfo"); }
    public android.view.accessibility.AccessibilityNodeInfo.Selection getSelection() { return (android.view.accessibility.AccessibilityNodeInfo.Selection) meglerProps.get("Selection"); }
    public long getSourceNodeId() { return (meglerProps.get("SourceNodeId") instanceof Long ? (Long) meglerProps.get("SourceNodeId") : 0L); }
    public java.lang.CharSequence getStateDescription() { return (java.lang.CharSequence) meglerProps.get("StateDescription"); }
    public java.lang.CharSequence getSupplementalDescription() { return (java.lang.CharSequence) meglerProps.get("SupplementalDescription"); }
    public java.lang.CharSequence getText() { return (java.lang.CharSequence) meglerProps.get("Text"); }
    public int getTextSelectionEnd() { return (meglerProps.get("TextSelectionEnd") instanceof Integer ? (Integer) meglerProps.get("TextSelectionEnd") : 0); }
    public int getTextSelectionStart() { return (meglerProps.get("TextSelectionStart") instanceof Integer ? (Integer) meglerProps.get("TextSelectionStart") : 0); }
    public java.lang.CharSequence getTooltipText() { return (java.lang.CharSequence) meglerProps.get("TooltipText"); }
    public android.view.accessibility.AccessibilityNodeInfo.TouchDelegateInfo getTouchDelegateInfo() { return (android.view.accessibility.AccessibilityNodeInfo.TouchDelegateInfo) meglerProps.get("TouchDelegateInfo"); }
    public android.view.accessibility.AccessibilityNodeInfo getTraversalAfter() { return (android.view.accessibility.AccessibilityNodeInfo) meglerProps.get("TraversalAfter"); }
    public android.view.accessibility.AccessibilityNodeInfo getTraversalBefore() { return (android.view.accessibility.AccessibilityNodeInfo) meglerProps.get("TraversalBefore"); }
    public java.lang.String getUniqueId() { return (java.lang.String) meglerProps.get("UniqueId"); }
    public java.lang.String getViewIdResourceName() { return (java.lang.String) meglerProps.get("ViewIdResourceName"); }
    public android.view.accessibility.AccessibilityWindowInfo getWindow() { return (android.view.accessibility.AccessibilityWindowInfo) meglerProps.get("Window"); }
    public int getWindowId() { return (meglerProps.get("WindowId") instanceof Integer ? (Integer) meglerProps.get("WindowId") : 0); }
    public boolean hasExtras() { return false; }
    public boolean hasRequestInitialAccessibilityFocus() { return false; }
    public boolean isAccessibilityDataSensitive() { return (meglerProps.get("AccessibilityDataSensitive") instanceof Boolean ? (Boolean) meglerProps.get("AccessibilityDataSensitive") : false); }
    public boolean isAccessibilityFocused() { return (meglerProps.get("AccessibilityFocused") instanceof Boolean ? (Boolean) meglerProps.get("AccessibilityFocused") : false); }
    public boolean isCheckable() { return (meglerProps.get("Checkable") instanceof Boolean ? (Boolean) meglerProps.get("Checkable") : false); }
    public boolean isChecked() { return (meglerProps.get("Checked") instanceof Boolean ? (Boolean) meglerProps.get("Checked") : false); }
    public boolean isClickable() { return (meglerProps.get("Clickable") instanceof Boolean ? (Boolean) meglerProps.get("Clickable") : false); }
    public boolean isContentInvalid() { return (meglerProps.get("ContentInvalid") instanceof Boolean ? (Boolean) meglerProps.get("ContentInvalid") : false); }
    public boolean isContextClickable() { return (meglerProps.get("ContextClickable") instanceof Boolean ? (Boolean) meglerProps.get("ContextClickable") : false); }
    public boolean isDismissable() { return (meglerProps.get("Dismissable") instanceof Boolean ? (Boolean) meglerProps.get("Dismissable") : false); }
    public boolean isEditable() { return (meglerProps.get("Editable") instanceof Boolean ? (Boolean) meglerProps.get("Editable") : false); }
    public boolean isEnabled() { return (meglerProps.get("Enabled") instanceof Boolean ? (Boolean) meglerProps.get("Enabled") : false); }
    public boolean isFieldRequired() { return (meglerProps.get("FieldRequired") instanceof Boolean ? (Boolean) meglerProps.get("FieldRequired") : false); }
    public boolean isFocusable() { return (meglerProps.get("Focusable") instanceof Boolean ? (Boolean) meglerProps.get("Focusable") : false); }
    public boolean isFocused() { return (meglerProps.get("Focused") instanceof Boolean ? (Boolean) meglerProps.get("Focused") : false); }
    public boolean isGranularScrollingSupported() { return (meglerProps.get("GranularScrollingSupported") instanceof Boolean ? (Boolean) meglerProps.get("GranularScrollingSupported") : false); }
    public boolean isHeading() { return (meglerProps.get("Heading") instanceof Boolean ? (Boolean) meglerProps.get("Heading") : false); }
    public boolean isImportantForAccessibility() { return (meglerProps.get("ImportantForAccessibility") instanceof Boolean ? (Boolean) meglerProps.get("ImportantForAccessibility") : false); }
    public boolean isLongClickable() { return (meglerProps.get("LongClickable") instanceof Boolean ? (Boolean) meglerProps.get("LongClickable") : false); }
    public boolean isMultiLine() { return (meglerProps.get("MultiLine") instanceof Boolean ? (Boolean) meglerProps.get("MultiLine") : false); }
    public boolean isPassword() { return (meglerProps.get("Password") instanceof Boolean ? (Boolean) meglerProps.get("Password") : false); }
    public boolean isScreenReaderFocusable() { return (meglerProps.get("ScreenReaderFocusable") instanceof Boolean ? (Boolean) meglerProps.get("ScreenReaderFocusable") : false); }
    public boolean isScrollable() { return (meglerProps.get("Scrollable") instanceof Boolean ? (Boolean) meglerProps.get("Scrollable") : false); }
    public boolean isSealed() { return (meglerProps.get("Sealed") instanceof Boolean ? (Boolean) meglerProps.get("Sealed") : false); }
    public boolean isSelected() { return (meglerProps.get("Selected") instanceof Boolean ? (Boolean) meglerProps.get("Selected") : false); }
    public boolean isShowingHintText() { return (meglerProps.get("ShowingHintText") instanceof Boolean ? (Boolean) meglerProps.get("ShowingHintText") : false); }
    public boolean isTextEntryKey() { return (meglerProps.get("TextEntryKey") instanceof Boolean ? (Boolean) meglerProps.get("TextEntryKey") : false); }
    public boolean isTextSelectable() { return (meglerProps.get("TextSelectable") instanceof Boolean ? (Boolean) meglerProps.get("TextSelectable") : false); }
    public boolean isVisibleToUser() { return (meglerProps.get("VisibleToUser") instanceof Boolean ? (Boolean) meglerProps.get("VisibleToUser") : false); }
    public boolean performAction(int p0) { return false; }
    public boolean performAction(int p0, android.os.Bundle p1) { return false; }
    public void recycle() {}
    public boolean refresh() { return false; }
    public boolean refresh(android.os.Bundle p0, boolean p1) { return false; }
    public boolean refreshWithExtraData(java.lang.String p0, android.os.Bundle p1) { return false; }
    public void removeAction(int actions) {
        for (java.util.Iterator<AccessibilityAction> i = mActions.iterator(); i.hasNext(); ) {
            int id = i.next().getId();
            if ((id & ACTION_TYPE_MASK) == 0 && (actions & id) != 0) i.remove();
        }
    }
    public boolean removeAction(AccessibilityAction action) { return mActions.remove(action); }
    public void removeAllActions() { mActions.clear(); }
    public boolean removeChild(android.os.IBinder p0) { return false; }
    public boolean removeChild(android.view.View p0) { return false; }
    public boolean removeChild(android.view.View p0, int p1) { return false; }
    public boolean removeLabeledBy(android.view.View p0) { return false; }
    public boolean removeLabeledBy(android.view.View p0, int p1) { return false; }
    public void setAccessibilityDataSensitive(boolean p0) { meglerProps.put("AccessibilityDataSensitive", Boolean.valueOf(p0)); }
    public void setAccessibilityFocused(boolean p0) { meglerProps.put("AccessibilityFocused", Boolean.valueOf(p0)); }
    public void setAvailableExtraData(java.util.List p0) { meglerProps.put("AvailableExtraData", p0); }
    public void setBoundsInParent(android.graphics.Rect p0) { meglerProps.put("BoundsInParent", p0); }
    public void setBoundsInScreen(android.graphics.Rect p0) { meglerProps.put("BoundsInScreen", p0); }
    public void setBoundsInWindow(android.graphics.Rect p0) { meglerProps.put("BoundsInWindow", p0); }
    public void setCanOpenPopup(boolean p0) { meglerProps.put("CanOpenPopup", Boolean.valueOf(p0)); }
    public void setCheckable(boolean p0) { meglerProps.put("Checkable", Boolean.valueOf(p0)); }
    public void setChecked(int p0) { meglerProps.put("Checked", Integer.valueOf(p0)); }
    public void setChecked(boolean p0) { meglerProps.put("Checked", Boolean.valueOf(p0)); }
    public void setClassName(java.lang.CharSequence p0) { meglerProps.put("ClassName", p0); }
    public void setClickable(boolean p0) { meglerProps.put("Clickable", Boolean.valueOf(p0)); }
    public void setCollectionInfo(android.view.accessibility.AccessibilityNodeInfo.CollectionInfo p0) { meglerProps.put("CollectionInfo", p0); }
    public void setCollectionItemInfo(android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo p0) { meglerProps.put("CollectionItemInfo", p0); }
    public void setConnectionId(int p0) { meglerProps.put("ConnectionId", Integer.valueOf(p0)); }
    public void setContainerTitle(java.lang.CharSequence p0) { meglerProps.put("ContainerTitle", p0); }
    public void setContentDescription(java.lang.CharSequence p0) { meglerProps.put("ContentDescription", p0); }
    public void setContentInvalid(boolean p0) { meglerProps.put("ContentInvalid", Boolean.valueOf(p0)); }
    public void setContextClickable(boolean p0) { meglerProps.put("ContextClickable", Boolean.valueOf(p0)); }
    public void setDismissable(boolean p0) { meglerProps.put("Dismissable", Boolean.valueOf(p0)); }
    public void setDrawingOrder(int p0) { meglerProps.put("DrawingOrder", Integer.valueOf(p0)); }
    public void setEditable(boolean p0) { meglerProps.put("Editable", Boolean.valueOf(p0)); }
    public void setEnabled(boolean p0) { meglerProps.put("Enabled", Boolean.valueOf(p0)); }
    public void setError(java.lang.CharSequence p0) { meglerProps.put("Error", p0); }
    public void setExpandedState(int p0) { meglerProps.put("ExpandedState", Integer.valueOf(p0)); }
    public void setExtraRenderingInfo(android.view.accessibility.AccessibilityNodeInfo.ExtraRenderingInfo p0) { meglerProps.put("ExtraRenderingInfo", p0); }
    public void setFieldRequired(boolean p0) { meglerProps.put("FieldRequired", Boolean.valueOf(p0)); }
    public void setFocusable(boolean p0) { meglerProps.put("Focusable", Boolean.valueOf(p0)); }
    public void setFocused(boolean p0) { meglerProps.put("Focused", Boolean.valueOf(p0)); }
    public void setGranularScrollingSupported(boolean p0) { meglerProps.put("GranularScrollingSupported", Boolean.valueOf(p0)); }
    public void setHeading(boolean p0) { meglerProps.put("Heading", Boolean.valueOf(p0)); }
    public void setHintText(java.lang.CharSequence p0) { meglerProps.put("HintText", p0); }
    public void setImportantForAccessibility(boolean p0) { meglerProps.put("ImportantForAccessibility", Boolean.valueOf(p0)); }
    public void setInputType(int p0) { meglerProps.put("InputType", Integer.valueOf(p0)); }
    public void setLabelFor(android.view.View p0) { meglerProps.put("LabelFor", p0); }
    public void setLabelFor(android.view.View p0, int p1) {}
    public void setLabeledBy(android.view.View p0) { meglerProps.put("LabeledBy", p0); }
    public void setLabeledBy(android.view.View p0, int p1) {}
    public void setLeashedParent(android.os.IBinder p0, int p1) {}
    public void setLiveRegion(int p0) { meglerProps.put("LiveRegion", Integer.valueOf(p0)); }
    public void setLongClickable(boolean p0) { meglerProps.put("LongClickable", Boolean.valueOf(p0)); }
    public void setMaxTextLength(int p0) { meglerProps.put("MaxTextLength", Integer.valueOf(p0)); }
    public void setMinDurationBetweenContentChanges(java.time.Duration p0) { meglerProps.put("MinDurationBetweenContentChanges", p0); }
    public void setMovementGranularities(int p0) { meglerProps.put("MovementGranularities", Integer.valueOf(p0)); }
    public void setMultiLine(boolean p0) { meglerProps.put("MultiLine", Boolean.valueOf(p0)); }
    public void setPackageName(java.lang.CharSequence p0) { meglerProps.put("PackageName", p0); }
    public void setPaneTitle(java.lang.CharSequence p0) { meglerProps.put("PaneTitle", p0); }
    public void setParent(android.view.View p0) { meglerProps.put("Parent", p0); }
    public void setParent(android.view.View p0, int p1) {}
    public void setPassword(boolean p0) { meglerProps.put("Password", Boolean.valueOf(p0)); }
    public void setQueryFromAppProcessEnabled(android.view.View p0, boolean p1) {}
    public void setRangeInfo(android.view.accessibility.AccessibilityNodeInfo.RangeInfo p0) { meglerProps.put("RangeInfo", p0); }
    public void setRequestInitialAccessibilityFocus(boolean p0) { meglerProps.put("RequestInitialAccessibilityFocus", Boolean.valueOf(p0)); }
    public void setScreenReaderFocusable(boolean p0) { meglerProps.put("ScreenReaderFocusable", Boolean.valueOf(p0)); }
    public void setScrollable(boolean p0) { meglerProps.put("Scrollable", Boolean.valueOf(p0)); }
    public void setSealed(boolean p0) { meglerProps.put("Sealed", Boolean.valueOf(p0)); }
    public void setSelected(boolean p0) { meglerProps.put("Selected", Boolean.valueOf(p0)); }
    public void setSelection(android.view.accessibility.AccessibilityNodeInfo.Selection p0) { meglerProps.put("Selection", p0); }
    public void setShowingHintText(boolean p0) { meglerProps.put("ShowingHintText", Boolean.valueOf(p0)); }
    public void setSource(android.view.View p0) { meglerProps.put("Source", p0); }
    public void setSource(android.view.View p0, int p1) {}
    public void setSourceNodeId(long p0, int p1) {}
    public void setStateDescription(java.lang.CharSequence p0) { meglerProps.put("StateDescription", p0); }
    public void setSupplementalDescription(java.lang.CharSequence p0) { meglerProps.put("SupplementalDescription", p0); }
    public void setText(java.lang.CharSequence p0) { meglerProps.put("Text", p0); }
    public void setTextEntryKey(boolean p0) { meglerProps.put("TextEntryKey", Boolean.valueOf(p0)); }
    public void setTextSelectable(boolean p0) { meglerProps.put("TextSelectable", Boolean.valueOf(p0)); }
    public void setTextSelection(int p0, int p1) {}
    public void setTooltipText(java.lang.CharSequence p0) { meglerProps.put("TooltipText", p0); }
    public void setTouchDelegateInfo(android.view.accessibility.AccessibilityNodeInfo.TouchDelegateInfo p0) { meglerProps.put("TouchDelegateInfo", p0); }
    public void setTraversalAfter(android.view.View p0) { meglerProps.put("TraversalAfter", p0); }
    public void setTraversalAfter(android.view.View p0, int p1) {}
    public void setTraversalBefore(android.view.View p0) { meglerProps.put("TraversalBefore", p0); }
    public void setTraversalBefore(android.view.View p0, int p1) {}
    public void setUniqueId(java.lang.String p0) { meglerProps.put("UniqueId", p0); }
    public void setViewIdResourceName(java.lang.String p0) { meglerProps.put("ViewIdResourceName", p0); }
    public void setVisibleToUser(boolean p0) { meglerProps.put("VisibleToUser", Boolean.valueOf(p0)); }
    public void writeToParcel(android.os.Parcel p0, int p1) { megler.Parcels.write(p0, this); }
    public void writeToParcelNoRecycle(android.os.Parcel p0, int p1) {}
    public static final class AccessibilityAction implements android.os.Parcelable {
        /** The standard actions, in the order they are made: each one's bit in a node's serialization flags. */
        public static final android.util.ArraySet<AccessibilityAction> sStandardActions = new android.util.ArraySet<>();
        public static final AccessibilityAction ACTION_FOCUS = new AccessibilityAction(AccessibilityNodeInfo.ACTION_FOCUS);
        public static final AccessibilityAction ACTION_CLEAR_FOCUS = new AccessibilityAction(AccessibilityNodeInfo.ACTION_CLEAR_FOCUS);
        public static final AccessibilityAction ACTION_SELECT = new AccessibilityAction(AccessibilityNodeInfo.ACTION_SELECT);
        public static final AccessibilityAction ACTION_CLEAR_SELECTION = new AccessibilityAction(AccessibilityNodeInfo.ACTION_CLEAR_SELECTION);
        public static final AccessibilityAction ACTION_CLICK = new AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK);
        public static final AccessibilityAction ACTION_LONG_CLICK = new AccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK);
        public static final AccessibilityAction ACTION_ACCESSIBILITY_FOCUS = new AccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS);
        public static final AccessibilityAction ACTION_CLEAR_ACCESSIBILITY_FOCUS = new AccessibilityAction(AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS);
        public static final AccessibilityAction ACTION_NEXT_AT_MOVEMENT_GRANULARITY = new AccessibilityAction(AccessibilityNodeInfo.ACTION_NEXT_AT_MOVEMENT_GRANULARITY);
        public static final AccessibilityAction ACTION_PREVIOUS_AT_MOVEMENT_GRANULARITY = new AccessibilityAction(AccessibilityNodeInfo.ACTION_PREVIOUS_AT_MOVEMENT_GRANULARITY);
        public static final AccessibilityAction ACTION_NEXT_HTML_ELEMENT = new AccessibilityAction(AccessibilityNodeInfo.ACTION_NEXT_HTML_ELEMENT);
        public static final AccessibilityAction ACTION_PREVIOUS_HTML_ELEMENT = new AccessibilityAction(AccessibilityNodeInfo.ACTION_PREVIOUS_HTML_ELEMENT);
        public static final AccessibilityAction ACTION_SCROLL_FORWARD = new AccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
        public static final AccessibilityAction ACTION_SCROLL_BACKWARD = new AccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
        public static final AccessibilityAction ACTION_COPY = new AccessibilityAction(AccessibilityNodeInfo.ACTION_COPY);
        public static final AccessibilityAction ACTION_PASTE = new AccessibilityAction(AccessibilityNodeInfo.ACTION_PASTE);
        public static final AccessibilityAction ACTION_CUT = new AccessibilityAction(AccessibilityNodeInfo.ACTION_CUT);
        public static final AccessibilityAction ACTION_SET_SELECTION = new AccessibilityAction(AccessibilityNodeInfo.ACTION_SET_SELECTION);
        public static final AccessibilityAction ACTION_EXPAND = new AccessibilityAction(AccessibilityNodeInfo.ACTION_EXPAND);
        public static final AccessibilityAction ACTION_COLLAPSE = new AccessibilityAction(AccessibilityNodeInfo.ACTION_COLLAPSE);
        public static final AccessibilityAction ACTION_DISMISS = new AccessibilityAction(AccessibilityNodeInfo.ACTION_DISMISS);
        public static final AccessibilityAction ACTION_SET_TEXT = new AccessibilityAction(AccessibilityNodeInfo.ACTION_SET_TEXT);
        public static final AccessibilityAction ACTION_SHOW_ON_SCREEN = new AccessibilityAction(android.R.id.accessibilityActionShowOnScreen);
        public static final AccessibilityAction ACTION_SCROLL_TO_POSITION = new AccessibilityAction(android.R.id.accessibilityActionScrollToPosition);
        public static final AccessibilityAction ACTION_SCROLL_UP = new AccessibilityAction(android.R.id.accessibilityActionScrollUp);
        public static final AccessibilityAction ACTION_SCROLL_LEFT = new AccessibilityAction(android.R.id.accessibilityActionScrollLeft);
        public static final AccessibilityAction ACTION_SCROLL_DOWN = new AccessibilityAction(android.R.id.accessibilityActionScrollDown);
        public static final AccessibilityAction ACTION_SCROLL_RIGHT = new AccessibilityAction(android.R.id.accessibilityActionScrollRight);
        public static final AccessibilityAction ACTION_PAGE_UP = new AccessibilityAction(android.R.id.accessibilityActionPageUp);
        public static final AccessibilityAction ACTION_PAGE_DOWN = new AccessibilityAction(android.R.id.accessibilityActionPageDown);
        public static final AccessibilityAction ACTION_PAGE_LEFT = new AccessibilityAction(android.R.id.accessibilityActionPageLeft);
        public static final AccessibilityAction ACTION_PAGE_RIGHT = new AccessibilityAction(android.R.id.accessibilityActionPageRight);
        public static final AccessibilityAction ACTION_CONTEXT_CLICK = new AccessibilityAction(android.R.id.accessibilityActionContextClick);
        public static final AccessibilityAction ACTION_SET_PROGRESS = new AccessibilityAction(android.R.id.accessibilityActionSetProgress);
        public static final AccessibilityAction ACTION_MOVE_WINDOW = new AccessibilityAction(android.R.id.accessibilityActionMoveWindow);
        public static final AccessibilityAction ACTION_SHOW_TOOLTIP = new AccessibilityAction(android.R.id.accessibilityActionShowTooltip);
        public static final AccessibilityAction ACTION_HIDE_TOOLTIP = new AccessibilityAction(android.R.id.accessibilityActionHideTooltip);
        public static final AccessibilityAction ACTION_PRESS_AND_HOLD = new AccessibilityAction(android.R.id.accessibilityActionPressAndHold);
        public static final AccessibilityAction ACTION_IME_ENTER = new AccessibilityAction(android.R.id.accessibilityActionImeEnter);
        public static final AccessibilityAction ACTION_DRAG_START = new AccessibilityAction(android.R.id.accessibilityActionDragStart);
        public static final AccessibilityAction ACTION_DRAG_DROP = new AccessibilityAction(android.R.id.accessibilityActionDragDrop);
        public static final AccessibilityAction ACTION_DRAG_CANCEL = new AccessibilityAction(android.R.id.accessibilityActionDragCancel);
        public static final AccessibilityAction ACTION_SHOW_TEXT_SUGGESTIONS = new AccessibilityAction(android.R.id.accessibilityActionShowTextSuggestions);
        public static final AccessibilityAction ACTION_SCROLL_IN_DIRECTION = new AccessibilityAction(android.R.id.accessibilityActionScrollInDirection);
        public static final AccessibilityAction ACTION_SET_EXTENDED_SELECTION = new AccessibilityAction(android.R.id.accessibilityActionSetExtendedSelection);
        public static final android.os.Parcelable.Creator<AccessibilityAction> CREATOR = new android.os.Parcelable.Creator<AccessibilityAction>() {
            public AccessibilityAction createFromParcel(android.os.Parcel in) { return new AccessibilityAction(in.readInt(), in.readString()); }
            public AccessibilityAction[] newArray(int size) { return new AccessibilityAction[size]; }
        };
        private final int mActionId;
        private final java.lang.CharSequence mLabel;
        public long mSerializationFlag = -1L;
        public AccessibilityAction(int actionId, java.lang.CharSequence label) {
            if ((actionId & ACTION_TYPE_MASK) == 0 && Integer.bitCount(actionId) != 1)
                throw new IllegalArgumentException("Invalid standard action id");
            mActionId = actionId;
            mLabel = label;
        }
        private AccessibilityAction(int standardActionId) {
            this(standardActionId, null);
            mSerializationFlag = 1L << sStandardActions.size();
            sStandardActions.add(this);
        }
        public int getId() { return mActionId; }
        public java.lang.CharSequence getLabel() { return mLabel; }
        public int describeContents() { return 0; }
        public void writeToParcel(android.os.Parcel out, int flags) { out.writeInt(mActionId); out.writeString(mLabel == null ? null : mLabel.toString()); }
        @Override public int hashCode() { return mActionId; }
        @Override public boolean equals(Object other) {
            return other == this || (other instanceof AccessibilityAction && mActionId == ((AccessibilityAction) other).mActionId);
        }
        @Override public String toString() { return "AccessibilityAction: " + mActionId + " - " + mLabel; }
    }
    public static final class CollectionInfo {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public static final int SELECTION_MODE_MULTIPLE = 2;
        public static final int SELECTION_MODE_NONE = 0;
        public static final int SELECTION_MODE_SINGLE = 1;
        public static final int UNDEFINED = -1;
        public CollectionInfo(int p0, int p1, boolean p2) {}
        public CollectionInfo(int p0, int p1, boolean p2, int p3) {}
        public CollectionInfo(int p0, int p1, boolean p2, int p3, int p4, int p5) {}
        public static android.view.accessibility.AccessibilityNodeInfo.CollectionInfo obtain(int p0, int p1, boolean p2) { return new CollectionInfo(); }
        public static android.view.accessibility.AccessibilityNodeInfo.CollectionInfo obtain(int p0, int p1, boolean p2, int p3) { return new CollectionInfo(); }
        public static android.view.accessibility.AccessibilityNodeInfo.CollectionInfo obtain(android.view.accessibility.AccessibilityNodeInfo.CollectionInfo p0) { return new CollectionInfo(); }
        public int getColumnCount() { return (meglerProps.get("ColumnCount") instanceof Integer ? (Integer) meglerProps.get("ColumnCount") : 0); }
        public int getImportantForAccessibilityItemCount() { return (meglerProps.get("ImportantForAccessibilityItemCount") instanceof Integer ? (Integer) meglerProps.get("ImportantForAccessibilityItemCount") : 0); }
        public int getItemCount() { return (meglerProps.get("ItemCount") instanceof Integer ? (Integer) meglerProps.get("ItemCount") : 0); }
        public int getRowCount() { return (meglerProps.get("RowCount") instanceof Integer ? (Integer) meglerProps.get("RowCount") : 0); }
        public int getSelectionMode() { return (meglerProps.get("SelectionMode") instanceof Integer ? (Integer) meglerProps.get("SelectionMode") : 0); }
        public boolean isHierarchical() { return (meglerProps.get("Hierarchical") instanceof Boolean ? (Boolean) meglerProps.get("Hierarchical") : false); }
        CollectionInfo() { this((int) 0, (int) 0, (boolean) false); }
        public static final class Builder {
            private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
            public Builder() {}
            public android.view.accessibility.AccessibilityNodeInfo.CollectionInfo build() { android.view.accessibility.AccessibilityNodeInfo.CollectionInfo x = new android.view.accessibility.AccessibilityNodeInfo.CollectionInfo(); x.meglerProps.putAll(meglerProps); return x; }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionInfo.Builder setColumnCount(int p0) { meglerProps.put("ColumnCount", Integer.valueOf(p0)); return this; }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionInfo.Builder setHierarchical(boolean p0) { meglerProps.put("Hierarchical", Boolean.valueOf(p0)); return this; }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionInfo.Builder setImportantForAccessibilityItemCount(int p0) { meglerProps.put("ImportantForAccessibilityItemCount", Integer.valueOf(p0)); return this; }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionInfo.Builder setItemCount(int p0) { meglerProps.put("ItemCount", Integer.valueOf(p0)); return this; }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionInfo.Builder setRowCount(int p0) { meglerProps.put("RowCount", Integer.valueOf(p0)); return this; }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionInfo.Builder setSelectionMode(int p0) { meglerProps.put("SelectionMode", Integer.valueOf(p0)); return this; }
        }
    }
    public static final class CollectionItemInfo {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public static final int SORT_DIRECTION_ASCENDING = 1;
        public static final int SORT_DIRECTION_DESCENDING = 2;
        public static final int SORT_DIRECTION_NONE = 0;
        public static final int SORT_DIRECTION_OTHER = 3;
        public CollectionItemInfo(int p0, int p1, int p2, int p3, boolean p4) {}
        public CollectionItemInfo(int p0, int p1, int p2, int p3, boolean p4, boolean p5) {}
        public CollectionItemInfo(java.lang.String p0, int p1, int p2, java.lang.String p3, int p4, int p5, boolean p6, boolean p7) {}
        public CollectionItemInfo(java.lang.String p0, int p1, int p2, java.lang.String p3, int p4, int p5, boolean p6, boolean p7, int p8) {}
        public static android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo obtain(int p0, int p1, int p2, int p3, boolean p4) { return new CollectionItemInfo(); }
        public static android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo obtain(int p0, int p1, int p2, int p3, boolean p4, boolean p5) { return new CollectionItemInfo(); }
        public static android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo obtain(android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo p0) { return new CollectionItemInfo(); }
        public static android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo obtain(java.lang.String p0, int p1, int p2, java.lang.String p3, int p4, int p5, boolean p6, boolean p7) { return new CollectionItemInfo(); }
        public int getColumnIndex() { return (meglerProps.get("ColumnIndex") instanceof Integer ? (Integer) meglerProps.get("ColumnIndex") : 0); }
        public int getColumnSpan() { return (meglerProps.get("ColumnSpan") instanceof Integer ? (Integer) meglerProps.get("ColumnSpan") : 0); }
        public java.lang.String getColumnTitle() { return (java.lang.String) meglerProps.get("ColumnTitle"); }
        public int getRowIndex() { return (meglerProps.get("RowIndex") instanceof Integer ? (Integer) meglerProps.get("RowIndex") : 0); }
        public int getRowSpan() { return (meglerProps.get("RowSpan") instanceof Integer ? (Integer) meglerProps.get("RowSpan") : 0); }
        public java.lang.String getRowTitle() { return (java.lang.String) meglerProps.get("RowTitle"); }
        public int getSortDirection() { return (meglerProps.get("SortDirection") instanceof Integer ? (Integer) meglerProps.get("SortDirection") : 0); }
        public boolean isHeading() { return (meglerProps.get("Heading") instanceof Boolean ? (Boolean) meglerProps.get("Heading") : false); }
        public boolean isSelected() { return (meglerProps.get("Selected") instanceof Boolean ? (Boolean) meglerProps.get("Selected") : false); }
        CollectionItemInfo() { this((int) 0, (int) 0, (int) 0, (int) 0, (boolean) false); }
        public static final class Builder {
            private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
            public Builder() {}
            public android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo build() { android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo x = new android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo(); x.meglerProps.putAll(meglerProps); return x; }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo.Builder setColumnIndex(int p0) { meglerProps.put("ColumnIndex", Integer.valueOf(p0)); return this; }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo.Builder setColumnSpan(int p0) { meglerProps.put("ColumnSpan", Integer.valueOf(p0)); return this; }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo.Builder setColumnTitle(java.lang.String p0) { meglerProps.put("ColumnTitle", p0); return this; }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo.Builder setHeading(boolean p0) { meglerProps.put("Heading", Boolean.valueOf(p0)); return this; }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo.Builder setRowIndex(int p0) { meglerProps.put("RowIndex", Integer.valueOf(p0)); return this; }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo.Builder setRowSpan(int p0) { meglerProps.put("RowSpan", Integer.valueOf(p0)); return this; }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo.Builder setRowTitle(java.lang.String p0) { meglerProps.put("RowTitle", p0); return this; }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo.Builder setSelected(boolean p0) { meglerProps.put("Selected", Boolean.valueOf(p0)); return this; }
            public android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo.Builder setSortDirection(int p0) { meglerProps.put("SortDirection", Integer.valueOf(p0)); return this; }
        }
    }
    public static final class ExtraRenderingInfo {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public static android.view.accessibility.AccessibilityNodeInfo.ExtraRenderingInfo obtain() { return new ExtraRenderingInfo(); }
        public android.util.Size getLayoutSize() { return (android.util.Size) meglerProps.get("LayoutSize"); }
        public float getTextSizeInPx() { return (meglerProps.get("TextSizeInPx") instanceof Float ? (Float) meglerProps.get("TextSizeInPx") : 0f); }
        public int getTextSizeUnit() { return (meglerProps.get("TextSizeUnit") instanceof Integer ? (Integer) meglerProps.get("TextSizeUnit") : 0); }
        public void setLayoutSize(int p0, int p1) {}
        public void setTextSizeInPx(float p0) { meglerProps.put("TextSizeInPx", Float.valueOf(p0)); }
        public void setTextSizeUnit(int p0) { meglerProps.put("TextSizeUnit", Integer.valueOf(p0)); }
        protected ExtraRenderingInfo() {}
    }
    public static final class RangeInfo {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public static android.view.accessibility.AccessibilityNodeInfo.RangeInfo INDETERMINATE;
        public static final int RANGE_TYPE_FLOAT = 1;
        public static final int RANGE_TYPE_INDETERMINATE = 3;
        public static final int RANGE_TYPE_INT = 0;
        public static final int RANGE_TYPE_PERCENT = 2;
        public RangeInfo(int p0, float p1, float p2, float p3) {}
        public static android.view.accessibility.AccessibilityNodeInfo.RangeInfo obtain(int p0, float p1, float p2, float p3) { return new RangeInfo(); }
        public float getCurrent() { return (meglerProps.get("Current") instanceof Float ? (Float) meglerProps.get("Current") : 0f); }
        public float getMax() { return (meglerProps.get("Max") instanceof Float ? (Float) meglerProps.get("Max") : 0f); }
        public float getMin() { return (meglerProps.get("Min") instanceof Float ? (Float) meglerProps.get("Min") : 0f); }
        public int getType() { return (meglerProps.get("Type") instanceof Integer ? (Integer) meglerProps.get("Type") : 0); }
        RangeInfo() { this((int) 0, (float) 0f, (float) 0f, (float) 0f); }
    }
    public static final class Selection implements android.os.Parcelable {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public static final android.os.Parcelable.Creator CREATOR = megler.Parcels.kept(android.view.accessibility.AccessibilityNodeInfo.Selection.class);
        public Selection(android.view.accessibility.AccessibilityNodeInfo.SelectionPosition p0, android.view.accessibility.AccessibilityNodeInfo.SelectionPosition p1) {}
        public int describeContents() { return 0; }
        public android.view.accessibility.AccessibilityNodeInfo.SelectionPosition getEnd() { return (android.view.accessibility.AccessibilityNodeInfo.SelectionPosition) meglerProps.get("End"); }
        public android.view.accessibility.AccessibilityNodeInfo.SelectionPosition getStart() { return (android.view.accessibility.AccessibilityNodeInfo.SelectionPosition) meglerProps.get("Start"); }
        public void writeToParcel(android.os.Parcel p0, int p1) { megler.Parcels.write(p0, this); }
        Selection() { this((android.view.accessibility.AccessibilityNodeInfo.SelectionPosition) null, (android.view.accessibility.AccessibilityNodeInfo.SelectionPosition) null); }
    }
    public static final class SelectionPosition implements android.os.Parcelable {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public static final android.os.Parcelable.Creator CREATOR = megler.Parcels.kept(android.view.accessibility.AccessibilityNodeInfo.SelectionPosition.class);
        public SelectionPosition(android.view.View p0, int p1) {}
        public SelectionPosition(android.view.View p0, int p1, int p2) {}
        public SelectionPosition(android.view.accessibility.AccessibilityNodeInfo p0, int p1) {}
        public int describeContents() { return 0; }
        public android.view.accessibility.AccessibilityNodeInfo getNode() { return (android.view.accessibility.AccessibilityNodeInfo) meglerProps.get("Node"); }
        public int getOffset() { return (meglerProps.get("Offset") instanceof Integer ? (Integer) meglerProps.get("Offset") : 0); }
        public void writeToParcel(android.os.Parcel p0, int p1) { megler.Parcels.write(p0, this); }
        SelectionPosition() { this((android.view.View) null, (int) 0); }
    }
    /** The regions of a view whose touches another view has, and those views (android.view.TouchDelegate). */
    public static final class TouchDelegateInfo implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator CREATOR = megler.Parcels.kept(android.view.accessibility.AccessibilityNodeInfo.TouchDelegateInfo.class);
        private final java.util.ArrayList<android.graphics.Region> mRegions = new java.util.ArrayList<>();
        private final java.util.ArrayList<android.view.View> mTargets = new java.util.ArrayList<>();
        public TouchDelegateInfo(java.util.Map<android.graphics.Region, android.view.View> targetMap) {
            if (targetMap == null || targetMap.isEmpty() || targetMap.containsKey(null) || targetMap.containsValue(null)) throw new IllegalArgumentException("targetMap must not be empty");
            for (java.util.Map.Entry<android.graphics.Region, android.view.View> e : targetMap.entrySet()) {
                mRegions.add(e.getKey());
                mTargets.add(e.getValue());
            }
        }
        public int getRegionCount() { return mRegions.size(); }
        public android.graphics.Region getRegionAt(int index) { return mRegions.get(index); }
        public AccessibilityNodeInfo getTargetForRegion(android.graphics.Region region) {
            final int at = mRegions.indexOf(region);
            return at < 0 ? null : mTargets.get(at).createAccessibilityNodeInfo();
        }
        public long getAccessibilityIdForRegion(android.graphics.Region region) { return 0L; }
        public int describeContents() { return 0; }
        public void writeToParcel(android.os.Parcel p0, int p1) { megler.Parcels.write(p0, this); }
    }
}
