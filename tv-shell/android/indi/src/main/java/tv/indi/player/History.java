package tv.indi.player;

import android.content.SharedPreferences;
import org.json.*;
import java.util.*;
import static tv.indi.player.Portal.*;

/** Store identifiers, never a playable link. Resolve history against each new subscription snapshot. */
final class History {
    static final int LIMIT=20;
    static final class Record {
        final String type,id,title,category,episode,season;
        Record(JSONObject o){
            type=o.optString("type");id=o.optString("id");title=o.optString("title");
            category=o.optString("group");episode=o.optString("episode");season=o.optString("season");
        }
        String key(){return type+"."+id;}
        boolean matches(Item item){return key().equals(item.key())&&category.equals(item.categoryId);}
    }
    static List<Record> read(String encoded){
        List<Record> rows=new ArrayList<>();
        try{
            JSONArray a=new JSONArray(encoded);
            for(int n=0;n<a.length()&&n<LIMIT;n++)if(a.optJSONObject(n)!=null)rows.add(new Record(a.getJSONObject(n)));
        }catch(JSONException ignored){}
        return rows;
    }
    static String bump(String encoded,Item parent,Item playing,String ep,boolean keep){
        JSONArray out=new JSONArray();
        try{
            if(keep)out.put(new JSONObject().put("type",parent.type).put("id",parent.id)
                .put("title",parent.live()?"":parent.name).put("group",parent.categoryId)
                .put("episode",ep).put("season",playing.id));
            JSONArray a=new JSONArray(encoded);
            for(int n=0;n<a.length()&&out.length()<LIMIT;n++){
                JSONObject o=a.optJSONObject(n);
                if(o!=null&&!new Record(o).key().equals(parent.key()))out.put(o);
            }
        }catch(JSONException ignored){}
        return out.toString();
    }
    static void save(SharedPreferences pref,String scope,Item parent,Item item,String ep,long at,long length){
        String key=scope+(item.live()?"recent":"continue");
        SharedPreferences.Editor edit=pref.edit();
        if(!item.live()){
            if(length<=0)return;
            edit.putLong(scope+"position."+item.key()+"."+ep,at);
            edit.putLong(scope+"duration."+item.key()+"."+ep,length);
            edit.putLong(scope+"progress."+parent.key(),Math.round(1000d*at/length));
        }
        edit.putString(key,bump(pref.getString(key,"[]"),parent,item,ep,item.live()||at>0)).apply();
    }
}
