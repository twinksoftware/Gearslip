// IMapVoice.aidl
package app.seb3thehacker.gearslip.api;

/**
 * Lets the map app in the car play its own spoken directions on the car's directions channel.
 * Bind it with the action app.seb3thehacker.gearslip.action.MAP_VOICE, in the package that
 * CarContext.getHostInfo() names. Gearslip answers only the map app it is showing.
 *
 * Methods keep their order, and new ones go at the end: the order is what both sides agree on.
 */
interface IMapVoice {
    /** The version of this interface the host speaks. This file is version 1. */
    int version();

    /**
     * The format to send, as {sample rate, channels}, for 16-bit PCM. Empty when the car can't
     * take the voice now. An answer that isn't empty keeps Gearslip's own spoken turns quiet
     * while this map app is the one shown.
     */
    int[] claim();

    /**
     * Plays one prompt. Write little-endian PCM in the claimed format to the other end of the
     * pipe, about 100 ms ahead of play, and close it when the prompt ends. A newer prompt
     * replaces one still playing. A pipe left open with nothing written for two seconds ends
     * its prompt. False when Gearslip refuses it: play the prompt on the phone instead.
     */
    boolean speak(in ParcelFileDescriptor pcm);
}
