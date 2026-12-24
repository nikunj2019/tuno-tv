package tv.indi.player;

import java.util.*;
import static tv.indi.player.Portal.*;

/** A connection owns all cached entries. No provider data crosses account switches. */
final class LibraryRows {
    final Map<String,String> selected=new HashMap<>();
    final Portal source;
    final Map<String,Map<String,String>> groups=new LinkedHashMap<>();
    final Map<String,List<Item>> first=new HashMap<>();
    final Map<String,Item> validated=new HashMap<>();
    boolean loading=true,error;
    LibraryRows(Portal p){
        source=p;groups.put(LIVE,p.groups);
    }
    List<Item> items(String type){
        List<Item> data=first.get(type);
        return data==null?Collections.emptyList():data;
    }
    boolean has(String type){
        Map<String,String> m=groups.get(type);
        if(m!=null&&!m.isEmpty()||!items(type).isEmpty())return true;
        if(SERIES.equals(type)&&groups.containsKey(MOVIE)){
            for(String s:groups.get(MOVIE).values())if(Grouping.shows(s))return true;
        }
        return false;
    }
    static class Batch {
        List<Item> items=new ArrayList<>();
        Map<String,String> labels=Collections.emptyMap();
        boolean failed;
    }
    // Use a bounded fallback if the first global page only contained hidden groups.
    Batch fetch(String type){
        Batch batch=new Batch();
        try{
            batch.labels=source.categories(type);
            if(!source.canList(type))return batch;
            for(int page=1;page<=3&&!source.closed;page++){
                Page p=source.listing(type,"*","",page);
                batch.items.addAll(p.items);
                if(!batch.items.isEmpty()||!p.hasMore)break;
            }
            if(batch.items.isEmpty()&&!batch.labels.isEmpty())
                batch.items.addAll(source.listing(type,batch.labels.keySet().iterator().next(),"",1).items);
        }catch(Exception e){batch.failed=true;}
        return batch;
    }
    void add(String type,Batch batch){
        groups.put(type,batch.labels);first.put(type,batch.items);
        for(Item i:batch.items)validated.put(i.key(),i);
        error|=batch.failed;
    }
    // Keep counts authoritative only after pagination is complete. During sync
    // every server-advertised category remains reachable via a scoped request.
    void live(List<Item> channels,boolean syncing){
        if(syncing){groups.put(LIVE,source.groups);return;}
        Set<String> ids=new HashSet<>();
        for(Item i:channels)if(!i.categoryId.isEmpty())ids.add(i.categoryId);
        Map<String,String> live=new LinkedHashMap<>();
        for(Map.Entry<String,String> row:source.groups.entrySet())
            if(ids.contains(row.getKey())||ids.isEmpty()&&!channels.isEmpty())live.put(row.getKey(),row.getValue());
        groups.put(LIVE,live);
    }
    static class Group {
        final String type,id,title,family,key;
        Group(String type,String id,String title){
            this.type=type;this.id=id;this.title=title;
            family=Grouping.family(title);key=groupKey(type,id);
        }
    }
    // UI-thread state, owned by one portal session. The All preview is never a
    // source of data for a selected group, even when one preview ID matches.
    private final Map<String,GroupFeed> feeds=new LinkedHashMap<String,GroupFeed>(8,.75f,true){
        @Override protected boolean removeEldestEntry(Map.Entry<String,GroupFeed> e){
            return size()>5;
        }
    };
    GroupFeed feed(Group group){
        GroupFeed feed=feeds.get(group.key);
        if(feed==null){feed=new GroupFeed(source,group);feeds.put(group.key,feed);}
        return feed;
    }
    static final class GroupFeed {
        final Portal source;
        final Group group;
        final List<Item> items=new ArrayList<>();
        private final Set<String> seen=new HashSet<>();
        private List<String> lastPage=Collections.emptyList();
        int next=1,total=-1,skipCount;
        boolean more=true,paused,loading,failed,filtered;
        GroupFeed(Portal source,Group group){this.source=source;this.group=group;}
        void append(Page page){
            if(source.closed||!more)return;
            int before=items.size();
            List<String> keys=new ArrayList<>();
            for(Item item:page.items){
                keys.add(item.key());
                if(!group.type.equals(item.type)||!group.id.equals(item.categoryId)
                        ||adult(item)||!source.allowed(item)){filtered=true;continue;}
                if(seen.add(item.key()))items.add(item);
            }
            // A server ignoring "p" must not cause an endless fetch loop.
            boolean repeated=!keys.isEmpty()&&keys.equals(lastPage);
            lastPage=keys;
            next++;
            more=page.hasMore&&!repeated;
            skipCount=items.size()==before?skipCount+1:0;
            paused=more&&skipCount>=3;
            if(!more)total=items.size();
            else if(filtered||page.total<items.size())total=-1;
            else total=page.total;
        }
    }
    List<Group> all(Set<String> pinned){
        List<Group> top=new ArrayList<>(),tail=new ArrayList<>();
        for(String type:new String[]{LIVE,MOVIE,SERIES}){
            Map<String,String> map=groups.get(type);
            if(map==null)continue;
            for(Map.Entry<String,String> e:map.entrySet()){
                if(adult(e.getValue()))continue;
                Group g=new Group(type,e.getKey(),e.getValue());
                (pinned.contains(g.key)?top:tail).add(g);
            }
        }
        top.addAll(tail);
        return top;
    }
    List<Item> verifyHistory(List<History.Record> records,Map<String,Item> known){
        List<Item> found=new ArrayList<>();
        int remaining=8;
        for(History.Record r:records){
            if(source.closed||remaining==0)break;
            if(!(MOVIE.equals(r.type)||SERIES.equals(r.type))||!source.canList(r.type))continue;
            Item item=known.get(r.key());
            if(item!=null&&r.matches(item))continue;
            try{
                Map<String,String> allowed=source.categories(r.type);
                if(!r.category.isEmpty()&&!allowed.isEmpty()&&!allowed.containsKey(r.category))continue;
                if(r.title.trim().isEmpty())continue;
                remaining--;
                for(Item i:source.listing(r.type,allowed.isEmpty()?"*":r.category,r.title,1).items)
                    if(r.matches(i)){found.add(i);break;}
            }catch(Exception ignored){}
        }
        return found;
    }
}
