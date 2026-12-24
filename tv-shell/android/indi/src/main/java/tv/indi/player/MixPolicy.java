package tv.indi.player;

/** A missing stream entitlement is not evidence that a specific limit applies. */
final class MixPolicy {
    static boolean mustUseOne(int max,int slots){return max>0 && max<slots;}
    static boolean useOne(int max,int slots,boolean preferOne){
        return slots>1 && (mustUseOne(max,slots)||preferOne);
    }
    static boolean eligible(boolean one,int playing,int position){
        return !one || playing==position;
    }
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
