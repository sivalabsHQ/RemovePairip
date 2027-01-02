package top.niunaijun.blackbox.fake.hook;
import java.lang.reflect.Method;
public abstract class MethodHook {
    protected String getMethodName() { return null; }
    protected Object beforeHook(Object base, Method method, Object[] args) { return null; }
    protected Object afterHook(Object result) { return result; }
    protected abstract Object hook(Object base, Method method, Object[] args);
    protected boolean isEnable() { return true; }
}
