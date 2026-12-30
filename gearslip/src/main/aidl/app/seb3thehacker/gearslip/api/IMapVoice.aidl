// IMapVoice.aidl
package app.seb3thehacker.gearslip.api;

/**
 * The map app in the car hands Gearslip its own spoken directions, for the car's directions
 * channel. Bound with the action app.seb3thehacker.gearslip.action.MAP_VOICE. Only the map app
 * Gearslip is showing in the car may call it.
 */
interface IMapVoice {
    /**
     * The directions channel's sample rate and channel count, as {rate, channels}, for 16-bit
     * PCM. Empty when Gearslip can't play the map app's voice now: no car, no directions
     * channel, spoken directions turned off, or directions set to ride in the music. A non-empty
     * answer also keeps Gearslip's own spoken turns quiet while this map app is shown, since it
     * speaks for itself.
     */
    int[] claim();

    /**
     * Plays one prompt. Write 16-bit little-endian PCM in the claimed format to the other end of
     * [pcm], at about the pace it should play, and close it when the prompt ends. Gearslip stops
     * forwarding when the pipe closes; what the car already holds still plays. A pipe left open
     * with nothing written for two seconds ends the prompt too. A newer prompt replaces one still
     * playing. False when Gearslip refused, for the same reasons claim() would, and the map app
     * should play it itself.
     */
    boolean speak(in ParcelFileDescriptor pcm);
}
