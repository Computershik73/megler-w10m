package android.renderscript;

import java.util.ArrayList;

/** Kernels run one after another, what one makes given to the next. */
public final class ScriptGroup extends BaseObj {
    private static final class Link {
        final Type type;
        final Script.KernelID from, to;
        final Script.FieldID field;
        Allocation between;
        Link(Type t, Script.KernelID from, Script.KernelID to, Script.FieldID field) {
            type = t;
            this.from = from;
            this.to = to;
            this.field = field;
        }
    }
    private ArrayList<Script.KernelID> mKernels = new ArrayList<>();
    private ArrayList<Link> mLinks = new ArrayList<>();
    private final java.util.HashMap<Script.KernelID, Allocation> mInputs = new java.util.HashMap<>(), mOutputs = new java.util.HashMap<>();

    protected ScriptGroup() { super(); }
    private ScriptGroup(RenderScript rs) { super(rs); }

    public void setInput(Script.KernelID s, Allocation a) {
        for (Script.KernelID k : mKernels)
            if (k.equals(s)) {
                mInputs.put(s, a);
                return;
            }
        throw new RSIllegalArgumentException("Script not found");
    }
    public void setOutput(Script.KernelID s, Allocation a) {
        for (Script.KernelID k : mKernels)
            if (k.equals(s)) {
                mOutputs.put(s, a);
                return;
            }
        throw new RSIllegalArgumentException("Script not found");
    }
    public void execute() {
        for (Script.KernelID k : mKernels) {
            Allocation in = mInputs.get(k), out = mOutputs.get(k);
            for (Link l : mLinks) {
                if (k.equals(l.to)) in = l.between;
                if (l.field != null && l.field.mScript == k.mScript && l.between != null) k.mScript.field(l.field.mSlot, l.between);
            }
            for (Link l : mLinks)
                if (k.equals(l.from)) {
                    if (l.between == null) l.between = Allocation.createTyped(mRS, l.type, Allocation.USAGE_SCRIPT);
                    if (out == null) out = l.between;
                }
            k.mScript.run(k.mSlot, in, out, null);
            // (One result for several, or for the group's output too.)
            for (Link l : mLinks) if (k.equals(l.from) && l.between != out) l.between.copyFrom(out);
        }
    }
    public Object[] execute(Object... inputs) {
        notRun();
        return new Object[0];
    }
    private static void notRun() { android.util.Log.w("Megler", "renderscript: a script group of closures (Builder2) is not run here"); }
    public void destroy() { super.destroy(); }

    public static final class Builder {
        private final RenderScript mRS;
        private final ScriptGroup mGroup;
        public Builder(RenderScript rs) {
            mRS = rs;
            mGroup = new ScriptGroup(rs);
        }
        public Builder addKernel(Script.KernelID k) {
            if (!mGroup.mLinks.isEmpty()) throw new RSInvalidStateException("Kernels may not be added once connections exist.");
            if (!mGroup.mKernels.contains(k)) mGroup.mKernels.add(k);
            return this;
        }
        private void known(Script.KernelID from) {
            if (!mGroup.mKernels.contains(from)) throw new RSInvalidStateException("From script not found.");
        }
        public Builder addConnection(Type t, Script.KernelID from, Script.FieldID to) {
            known(from);
            boolean found = false;
            for (Script.KernelID k : mGroup.mKernels) found |= k.mScript == to.mScript;
            if (!found) throw new RSInvalidStateException("To script not found.");
            mGroup.mLinks.add(new Link(t, from, null, to));
            return this;
        }
        public Builder addConnection(Type t, Script.KernelID from, Script.KernelID to) {
            known(from);
            if (!mGroup.mKernels.contains(to)) throw new RSInvalidStateException("To script not found.");
            mGroup.mLinks.add(new Link(t, from, to, null));
            return this;
        }
        /** The kernels in an order in which each has what it needs. */
        public ScriptGroup create() {
            if (mGroup.mKernels.isEmpty()) throw new RSInvalidStateException("Empty script groups are not allowed");
            final ArrayList<Script.KernelID> left = new ArrayList<>(mGroup.mKernels), order = new ArrayList<>();
            while (!left.isEmpty()) {
                Script.KernelID next = null;
                for (Script.KernelID k : left) {
                    boolean waits = false;
                    for (Link l : mGroup.mLinks)
                        waits |= left.contains(l.from) && (k.equals(l.to) || l.field != null && l.field.mScript == k.mScript && !k.equals(l.from));
                    if (!waits) {
                        next = k;
                        break;
                    }
                }
                if (next == null) throw new RSInvalidStateException("Loops in group not allowed.");
                left.remove(next);
                order.add(next);
            }
            mGroup.mKernels = order;
            return mGroup;
        }
    }

    // ---- Android 6's groups of closures: made, not run
    public static final class Closure extends BaseObj {
        private final Future mReturn = new Future();
        protected Closure() { super(); }
        public void destroy() { super.destroy(); }
        protected void finalize() throws Throwable { super.finalize(); }
        public Future getReturn() { return mReturn; }
        public Future getGlobal(Script.FieldID field) { return new Future(); }
    }
    public static final class Future {
        protected Future() {}
    }
    public static final class Input {
        protected Input() {}
    }
    public static final class Binding {
        private final Script.FieldID mField;
        private final Object mValue;
        public Binding(Script.FieldID field, Object value) {
            mField = field;
            mValue = value;
        }
        Script.FieldID getField() { return mField; }
        Object getValue() { return mValue; }
    }
    public static final class Builder2 {
        private final RenderScript mRS;
        public Builder2(RenderScript rs) { mRS = rs; }
        public Closure addKernel(Script.KernelID k, Type returnType, Object... argsAndBindings) { return new Closure(); }
        public Closure addInvoke(Script.InvokeID invoke, Object... argsAndBindings) { return new Closure(); }
        public Input addInput() { return new Input(); }
        public ScriptGroup create(String name, Future... outputs) {
            if (name == null || name.isEmpty() || name.length() > 100 || !name.equals(name.replaceAll("[^a-zA-Z0-9-]", "_"))) throw new RSIllegalArgumentException("invalid script group name");
            notRun();
            return new ScriptGroup(mRS);
        }
    }
}
