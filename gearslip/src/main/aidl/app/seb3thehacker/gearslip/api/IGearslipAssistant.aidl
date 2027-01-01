// IGearslipAssistant.aidl
package app.seb3thehacker.gearslip.api;

import app.seb3thehacker.gearslip.api.IAssistantCallback;

interface IGearslipAssistant {
    /** Return the highest version both sides speak. The host passes the version it offers. */
    int negotiate(int hostVersion);

    /** Answer the phrase in requestJson through the callback, on any thread. */
    oneway void ask(String requestId, String requestJson, IAssistantCallback callback);

    /** The host no longer wants the answer to this request. */
    oneway void cancel(String requestId);
}
