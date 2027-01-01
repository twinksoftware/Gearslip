// IAssistantCallback.aidl
package app.seb3thehacker.gearslip.api;

oneway interface IAssistantCallback {
    void onAnswer(String requestId, String answerJson);

    /** The assistant failed. It carries no reason, because a reason could repeat the phrase. */
    void onError(String requestId);
}
