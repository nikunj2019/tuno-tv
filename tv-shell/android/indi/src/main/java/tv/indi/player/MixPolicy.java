package tv.indi.player;

/** Each failed grid feed waits for an explicit retry, independently of the others. */
final class MixPolicy {
    static boolean retry(boolean grid,boolean enabled,boolean temporary,int attempts){
        return !grid && enabled && temporary && attempts<2;
    }
    static boolean retryHttp(int code){return code==408||code>=500&&code<600;}
    static String httpText(int code){
        if(code==429)return "HTTP 429  •  Too many requests. Wait before retrying.";
        if(code==401||code==403)return "HTTP "+code+"  •  Access denied by the server";
        if(code==404||code==410)return "HTTP "+code+"  •  Stream link unavailable";
        return "HTTP "+code+"  •  Stream request failed";
    }
}
