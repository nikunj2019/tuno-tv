package tv.indi.player;

/** Same bounded retry rule for a single channel and each independently playing tile. */
final class MixPolicy {
    static boolean retry(boolean enabled,int attempt){
        return enabled && attempt>0 && attempt<=2;
    }
}
