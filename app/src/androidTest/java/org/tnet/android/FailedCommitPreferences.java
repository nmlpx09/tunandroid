// SPDX-License-Identifier: GPL-2.0
package org.tnet.android;

import android.content.SharedPreferences;
import java.lang.reflect.Proxy;

/** Models the in-memory mutation that can happen even when a disk commit fails. */
final class FailedCommitPreferences {
    private FailedCommitPreferences() {}
    static SharedPreferences wrap(SharedPreferences prefs) {
        return (SharedPreferences) Proxy.newProxyInstance(SharedPreferences.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class}, (proxy, method, args) -> {
                    if (!method.getName().equals("edit")) return method.invoke(prefs, args);
                    SharedPreferences.Editor editor = prefs.edit();
                    return Proxy.newProxyInstance(SharedPreferences.Editor.class.getClassLoader(),
                            new Class<?>[]{SharedPreferences.Editor.class}, (editorProxy, editMethod, editArgs) -> {
                                Object result = editMethod.invoke(editor, editArgs);
                                if (editMethod.getName().equals("commit")) return false;
                                return result == editor ? editorProxy : result;
                            });
                });
    }
}
