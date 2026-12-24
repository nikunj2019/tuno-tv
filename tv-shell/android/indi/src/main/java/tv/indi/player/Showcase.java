package tv.indi.player;

import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;
import com.bumptech.glide.Glide;
import java.util.*;
import java.util.List;
import static tv.indi.player.Portal.*;
import static tv.indi.player.LibraryRows.Group;

/** Home is a set of focusable shelves, populated only by the current subscription. */
abstract class Showcase extends Playback {
    abstract void navigation(String tab);
    abstract void section(String tab);
    abstract void details(Item i,Runnable parent);
    abstract Item last();
    abstract boolean starred(Item i);
    abstract void epg(Item i,Runnable done);
    abstract void openGroup(String kind,String id);
    abstract void allLive(boolean channels);
    abstract boolean indexedFavorite(Item item);
    abstract void playFromHome(Item item,Runnable parent);
    abstract boolean syncing();

    LibraryRows library;
    boolean startupPending;
    private HomePage current;
    private Bitmap topics;
    boolean atHome(){return current!=null;}
    boolean available(String tab){
        if(library==null)return "settings".equals(tab)||"home".equals(tab);
        if(LIVE.equals(tab)||"guide".equals(tab)||"mix".equals(tab))
            return !channels.isEmpty()||syncing()||library.has(LIVE);
        if(MOVIE.equals(tab)||SERIES.equals(tab))return library.loading||library.has(tab);
        return true;
    }
    void loadLibrary(Runnable ready){
        LibraryRows data=library;
        int[] left={2};
        for(String type:new String[]{MOVIE,SERIES})pool.execute(()->{
            LibraryRows.Batch batch=data.fetch(type);
            ui.post(()->{
                if(data!=library||data.source.closed||isDestroyed())return;
                data.add(type,batch);
                if(--left[0]!=0)return;
                data.loading=false;
                refreshShowcase();ready.run();
                List<History.Record> ids=History.read(pref.getString(scope+"continue","[]"));
                Map<String,Item> known=new HashMap<>(data.validated);
                if(!ids.isEmpty())pool.execute(()->{
                    List<Item> verified=data.verifyHistory(ids,known);
                    ui.post(()->{
                        if(data!=library||data.source.closed||verified.isEmpty())return;
                        for(Item i:verified)data.validated.put(i.key(),i);
                        refreshShowcase();
                    });
                });
            });
        });
    }
    @Override void clear(Runnable b){
        if(current!=null)current.dispose();
        current=null;super.clear(b);
    }
    void homeTab(View v){if(current!=null)current.tab=v;}
    void homeHeader(View v){}
    void homeContent(){if(current!=null)current.focusTop();}
    void showcase(){displayHome("",null);}
    void displayHome(String filter,String key){
        if(library==null)return;
        clear(this::finish);layer.setBackgroundColor(INK);
        HomePage h=new HomePage(filter,key);current=h;
        redraw=()->displayHome(h.filter,h.focusKey());
        back=()->{
            if(!h.filter.isEmpty()){displayHome("", "filter:"+h.filter);return;}
            if(h.scroll.getScrollY()>d(3)||getCurrentFocus()!=h.first()){
                h.first().requestFocusFromTouch();h.scroll.smoothScrollTo(0,0);
            }else finish();
        };
        h.render();navigation("home");h.restore();
    }
    void refreshShowcase(){
        HomePage h=current;
        if(h!=null&&h.source==portal&&page==h.mark)displayHome(h.filter,h.focusKey());
    }

    static int topic(Item i){
        String name=i.name.toUpperCase(Locale.ROOT),g=name+" "+i.group.toUpperCase(Locale.ROOT);
        int hash=i.id.hashCode()&0x7fffffff;
        if(name.contains("WEATHER"))return 3;
        if(name.contains("CP24")||name.contains("CANADA"))return 2;
        if(g.contains("NEWS")||g.contains("CNN")||g.contains("CNBC"))return g.contains("HINDI")?0:g.contains("ENGLISH")?1:hash%2;
        if(g.contains("CRICKET")||g.contains("WILLOW")||g.contains("IPL "))return 4;
        if(g.contains("BASKET")||g.contains("NBA"))return 6;
        if(g.contains("TENNIS"))return 7;
        if(g.contains("FOOTBALL")||g.contains("SOCCER"))return 5;
        if(Grouping.sports(g))return 4+hash%4;
        if(g.contains("RELIG")||g.contains("DEVOT")||g.contains("SPIRIT"))return 11;
        if(g.contains("MUSIC")||g.contains("MTV"))return 10;
        if(g.contains("GUJAR")||g.contains("DANCE"))return 8;
        if(g.contains("MOVIE")||g.contains("CINEMA")||g.contains("DRAMA"))return 9;
        return -1;
    }
    final class Art extends View{
        final int index;
        final Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG);
        final Rect src=new Rect(),dst=new Rect();
        Art(int n){
            super(Showcase.this);index=n;
            if(topics==null)topics=BitmapFactory.decodeResource(getResources(),R.drawable.topics);
        }
        @Override protected void onDraw(Canvas canvas){
            if(topics==null||getWidth()==0)return;
            int w=topics.getWidth()/4,h=topics.getHeight()/3;
            int l=index%4*w+3,t=index/4*h+3;
            int visible=Math.min(h-6,(w-6)*getHeight()/getWidth());
            t+=(h-6-visible)/6;
            src.set(l,t,l+w-6,t+visible);dst.set(0,0,getWidth(),getHeight());
            canvas.drawBitmap(topics,src,dst,paint);
        }
    }
    private static final int[] TINT={0xff187b81,0xff3258a5,0xff613893,0xff943858,0xff1c7061,0xff945e20};
    private final class HomePage {
        final int mark=page;
        final Portal source=portal;
        final HomePrefs options=new HomePrefs(pref,scope);
        final Set<String> pins=options.pinned(),preferred=options.preferred();
        final List<Group> groups=library.all(pins);
        final List<String> enabled=options.rows();
        final ScrollView scroll=new ScrollView(Showcase.this);
        final LinearLayout column=new LinearLayout(Showcase.this);
        final ArrayList<ArrayList<View>> rows=new ArrayList<>();
        final Map<String,View> targets=new LinkedHashMap<>();
        final Set<String> requested=new HashSet<>();
        final List<Item> visibleLive=new ArrayList<>(),movies=new ArrayList<>(),series=new ArrayList<>();
        final Map<String,String> families=new HashMap<>();
        final int density=options.density(),inset=28,gutter=9;
        final LinkedHashSet<String> filters=new LinkedHashSet<>();
        String filter,restore;
        View tab,initial;
        int contentRows;
        boolean waiting;
        HomePage(String family,String key){
            for(Group group:groups){filters.add(group.family);families.put(group.key,group.family);}
            filter=filters.contains(family)?family:"";restore=key;
        }
        String focusKey(){
            View active=getCurrentFocus();
            for(Map.Entry<String,View> e:targets.entrySet())if(e.getValue()==active)return e.getKey();
            if(active instanceof TextView)return "nav:"+((TextView)active).getText();
            return restore;
        }
        View first(){return initial==null?tab:initial;}
        void focusTop(){if(!rows.isEmpty()&&!rows.get(0).isEmpty())rows.get(0).get(0).requestFocus();else first().requestFocus();}
        void restore(){
            View target=restore==null?null:targets.get(restore);
            if(restore!=null&&restore.startsWith("nav:")){
                for(int i=0;i<layer.getChildCount();i++){
                    View v=layer.getChildAt(i);
                    if(v instanceof TextView&&("nav:"+((TextView)v).getText()).equals(restore))target=v;
                }
            }
            if(target==null&&restore!=null&&restore.contains(":")&&!restore.startsWith("filter:")){
                String suffix=restore.substring(restore.indexOf(':'));
                for(Map.Entry<String,View> e:targets.entrySet())if(e.getKey().endsWith(suffix)){target=e.getValue();break;}
            }
            View v=target!=null?target:first();
            v.requestFocusFromTouch();
            scroll.post(()->{if(mark==page&&v.isFocused())ensure(v);});
        }
        void releaseArt(View v){
            if(v instanceof ImageView&&!isDestroyed())Glide.with(Showcase.this).clear((ImageView)v);
            else if(v instanceof ViewGroup){
                ViewGroup g=(ViewGroup)v;
                for(int i=0;i<g.getChildCount();i++)releaseArt(g.getChildAt(i));
            }
        }
        void dispose(){releaseArt(column);}
        void put(FrameLayout host,View child,int x,int y,int w,int h){
            FrameLayout.LayoutParams l=new FrameLayout.LayoutParams(w<0?w:dx(w),h<0?h:d(h));
            l.leftMargin=dx(x);l.topMargin=d(y);host.addView(child,l);
        }
        TextView write(FrameLayout host,String value,int x,int y,int w,int h,int size,int color,boolean bold){
            TextView t=label(value,size,color,bold);put(host,t,x,y,w,h);return t;
        }
        boolean matches(Item i){
            if(adult(i))return false;
            if(filter.isEmpty())return true;
            return filter.equals(families.get(groupKey(i.type,i.categoryId)));
        }
        void render(){
            scroll.setVerticalScrollBarEnabled(false);scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
            scroll.setFocusable(false);scroll.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
            column.setOrientation(LinearLayout.VERTICAL);column.setPadding(0,0,0,d(18));
            scroll.addView(column,MATCH,WRAP);box(layer,scroll,0,45,MATCH,vh()-45);
            if(!filters.isEmpty()){
                Rail bar=new Rail("",26);
                bar.chip("All","");
                for(String name:Grouping.promote(filters,preferred))bar.chip(name,name);

            }
            for(Item i:channels)if(matches(i))visibleLive.add(i);
            for(Item i:library.items(MOVIE))if(matches(i)){
                if(MainActivity.isShow(i))series.add(i);else movies.add(i);
            }
            for(Item i:library.items(SERIES))if(matches(i))series.add(i);
            if(!library.loading&&enabled.contains("movies"))addScoped(MOVIE,movies,false);
            if(!library.loading&&enabled.contains("series")){
                addScoped(SERIES,series,false);
                if(series.isEmpty())addScoped(MOVIE,series,true);
            }
            if(!filter.isEmpty()&&visibleLive.isEmpty()&&syncing())addScoped(LIVE,visibleLive,false);
            shelves();
            if(contentRows==0){
                boolean busy=library.loading||syncing()||waiting;
                TextView msg=label(busy?"Loading your library…":!filter.isEmpty()?"No titles in this group":
                     library.error?"Couldn’t load the catalog":"No titles to show",23,TEXT,true);
                msg.setGravity(Gravity.CENTER);column.addView(msg,MATCH,d(112));
                Rail help=new Rail("",44);
                help.end("Settings",()->section("settings"));
                if(!filter.isEmpty())help.end("Show all",()->displayHome("",null));
            }
        }
        void addScoped(String kind,List<Item> list,boolean shows){
            if(!list.isEmpty())return;
            if(filter.isEmpty()&&!shows)return;
            int attempts=0;
            for(Group g:groups){
                if(!kind.equals(g.type)||!filter.isEmpty()&&!filter.equals(g.family))continue;
                if(MOVIE.equals(kind)&&Grouping.shows(g.title)!=shows)continue;
                if(++attempts>3)return;
                List<Item> cached=library.first.get(g.key);
                if(cached!=null){
                    for(Item item:cached)if(matches(item))list.add(item);
                    if(!list.isEmpty())return;
                    continue;
                }
                waiting=true;
                LibraryRows owner=library;
                pool.execute(()->{
                    try{
                        List<Item> items=source.listing(kind,g.id,"",1).items;
                        ui.post(()->{
                            if(owner!=library||source.closed)return;
                            owner.first.put(g.key,items);
                            if(page==mark)refreshShowcase();
                        });
                    }catch(Exception ignored){
                        ui.post(()->{
                            if(owner!=library||source.closed)return;
                            owner.first.put(g.key,Collections.emptyList());owner.error=true;
                            if(page==mark)refreshShowcase();
                        });
                    }
                });
                return;
            }
        }
        void shelves(){
            List<Item> recent=recentChannels(),favs=new ArrayList<>(),sports=new ArrayList<>(),frequent=new ArrayList<>();
            Map<String,Integer> scores=new LinkedHashMap<>();
            for(Item i:recent)if(matches(i)){
                String f=families.get(groupKey(LIVE,i.categoryId));
                if(f!=null)scores.put(f,scores.containsKey(f)?scores.get(f)+1:1);
            }
            String best=null;int highest=1;
            for(Map.Entry<String,Integer> e:scores.entrySet())if(e.getValue()>highest){highest=e.getValue();best=e.getKey();}
            Set<String> sportsGroups=new HashSet<>();
            for(Group g:groups)if(Grouping.sports(g.title))sportsGroups.add(g.key);
            for(Item i:visibleLive){
                if(indexedFavorite(i))favs.add(i);
                String key=groupKey(LIVE,i.categoryId);
                if(sportsGroups.contains(key))sports.add(i);
                if(best!=null&&best.equals(families.get(key)))frequent.add(i);
            }
            List<Item> keep=new ArrayList<>();
            for(History.Record r:History.read(pref.getString(scope+"continue","[]"))){
                Item i=library.validated.get(r.key());
                if(i!=null&&r.matches(i)&&source.allowed(i)&&matches(i))keep.add(i);
            }
            if(enabled.contains("groups")&&(!pins.isEmpty()||!filter.isEmpty()))groupRow(true);
            // A new account with only one or two recent plays should not spend
            // most of its first screen on nearly empty shelves.
            if(enabled.equals(HomePrefs.DEFAULT)&&favs.isEmpty()&&keep.size()+recent.size()>0
                &&keep.size()+recent.size()<4-density&&filter.isEmpty()){
                List<Item> compact=new ArrayList<>(keep);
                for(Item i:recent)if(matches(i))compact.add(i);
                if(!compact.isEmpty()){
                    Map<Integer,String> headings=new LinkedHashMap<>();
                    if(!keep.isEmpty())headings.put(0,"Continue watching");
                    if(compact.size()>keep.size())headings.put(keep.size(),"Recently watched");
                    int split=compact.size();
                    for(Item i:diverse()){
                        if(!compact.contains(i))compact.add(i);
                        if(compact.size()>=4-density)break;
                    }
                    if(compact.size()>split)headings.put(split,"Live now");
                    cards("compact",headings.get(0),compact,0,null,headings);
                }
            }
            for(String row:enabled)switch(row){
                case "continue": cards(row,"Continue watching",keep,0,null);break;
                case "recent": cards(row,"Recently watched",recent,0,null);break;
                case "favorites": cards(row,"Favorites",favs,1,()->openGroup(LIVE,"@favorites"));break;
                case "live": cards(row,shown.isEmpty()?"Live now":"More live channels",diverse(),1,()->allLive(true));break;
                case "movies": cards(row,filter.isEmpty()?"Movies":filter+"  ·  Movies",movies,2,()->section(MOVIE));break;
                case "series": cards(row,filter.isEmpty()?"Series":filter+"  ·  Series",series,2,()->section(SERIES));break;
                case "sports": if(sports.size()!=visibleLive.size())cards(row,"Live sports",sports,1,()->section("mix"));break;
                case "frequent": if(!frequent.isEmpty()&&filter.isEmpty())cards(row,"More in "+best,frequent,1,null);break;
                case "groups": if(filter.isEmpty())groupRow(false);break;
            }
        }
        List<Item> diverse(){
            List<Item> data=new ArrayList<>();
            Set<String> seen=new HashSet<>();
            for(int pass=0;pass<2;pass++){
                for(Item i:visibleLive){
                    String key=groupKey(LIVE,i.categoryId);
                    if(pass==0&&!pins.contains(key)&&!preferred.contains(families.get(key)))continue;
                    if(seen.add(key))data.add(i);
                    if(data.size()==14)return data;
                }
            }
            for(Item i:visibleLive){if(!data.contains(i))data.add(i);if(data.size()==14)break;}
            return data;
        }
        void groupRow(boolean top){
            Rail rail=null;
            for(Group g:groups){
                if(filter.isEmpty()?pins.contains(g.key)!=top:!filter.equals(g.family))continue;
                if(rail==null)rail=new Rail(!top?"More groups":filter.isEmpty()?"Pinned groups":filter+" groups",45);
                int w=Math.min(245,Math.max(135,25+g.title.length()*8));
                FrameLayout card=rail.tile(w,0xff25262f,"group:"+g.key,()->openGroup(g.type,g.id));
                write(card,g.title,10,4,w-20,20,13,TEXT,true);
                write(card,LIVE.equals(g.type)?"Live TV":MOVIE.equals(g.type)?"Movies":"Series",10,24,w-20,16,11,MINT,false);
                if(rail.tiles.size()>=20&&filter.isEmpty()&&!top)break;
            }
        }
        final Set<String> shown=new HashSet<>();
        void cards(String id,String heading,List<Item> data,int style,Runnable more){
            cards(id,heading,data,style,more,null);
        }
        void cards(String id,String heading,List<Item> data,int style,Runnable more,Map<Integer,String> headings){
            boolean posters=style==2,wide=style==0;
            int n=posters?8-2*density:wide?4-density:5-density;
            int w=(960-inset*2+gutter)/n-gutter;
            int h=posters?Math.round(w*1.37f):Math.round(w*.54f);
            Rail rail=null;
            Set<Integer> usedArt=new HashSet<>();
            for(Item i:data){
                if(!matches(i)||shown.contains(i.key())&&!id.equals("favorites"))continue;
                if(rail==null){
                    rail=new Rail(heading,h);
                    if(headings!=null)for(Map.Entry<Integer,String> caption:headings.entrySet())
                        if(caption.getKey()>0)rail.title(caption.getValue(),inset+caption.getKey()*(w+gutter));
                }
                shown.add(i.key());
                String key=id+":"+i.key();
                Runnable parent=()->displayHome(filter,key);
                FrameLayout card=rail.tile(w,TINT[(i.id.hashCode()&0x7fffffff)%TINT.length],key,()->{
                    if(i.live())playFromHome(i,parent);
                    else if(wide&&!MainActivity.isShow(i))playFromHome(i,parent);
                    else details(i,parent);
                });
                card.setContentDescription(i.name+"   "+i.group);
                if(i.live()){
                    int index=topic(i);
                    if(index>=0&&usedArt.add(index))put(card,new Art(index),0,0,MATCH,MATCH);
                    else{
                        TextView monogram=write(card,Browse.initials(i.name),11,3,w-22,h-22,Math.min(43,h/2),0x35ffffff,true);
                        monogram.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
                    }
                }
                if(!i.art.isEmpty()){
                    ImageView image=new ImageView(Showcase.this);
                    boolean logo=i.live()&&Portal.first(i.data,"cover","screenshot_uri","poster_url").isEmpty();
                    if(logo){
                        put(card,image,9,7,48,28);
                        Glide.with(Showcase.this).load(i.art).fitCenter().into(image);
                    }else{
                        put(card,image,0,0,MATCH,MATCH);
                        Glide.with(Showcase.this).load(i.art).centerCrop().into(image);
                    }
                }else if(posters){
                    TextView title=write(card,i.name,8,4,w-16,h-28,14,TEXT,true);
                    title.setSingleLine(false);title.setMaxLines(4);title.setGravity(Gravity.CENTER);
                }
                View shade=new View(Showcase.this);
                shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    posters?new int[]{0,0,0,0,0x60000000,0xf208080b}:new int[]{0x14000000,0x09000000,0x75000000,0xf009090d}));
                put(card,shade,0,0,MATCH,MATCH);
                if(i.live()){
                    TextView number=write(card,(starred(i)?"★  ":"")+i.num,w-75,6,66,17,12,Color.WHITE,true);
                    number.setShadowLayer(d(4),0,0,Color.BLACK);number.setGravity(Gravity.END);
                    View dot=new View(Showcase.this);dot.setBackground(shape(0xffff3c51,4,0));put(card,dot,9,h-34,7,7);
                    TextView name=write(card,i.name,21,h-41,w-28,21,wide?17:15,Color.WHITE,true);
                    name.setShadowLayer(d(3),0,0,Color.BLACK);
                    TextView sub=write(card,i.now.isEmpty()?i.group:i.now,9,h-21,w-17,17,12,0xffdedee2,false);
                    Runnable update=()->{
                        if(page!=mark)return;
                        if(!i.now.isEmpty())sub.setText(i.now);
                        if(!i.guideFresh()&&requested.add(i.key()))epg(i,()->{
                            requested.remove(i.key());if(!i.now.isEmpty())sub.setText(i.now);
                        });
                    };
                    card.setTag(update);
                    if(contentRows<=2&&rail.tiles.size()<=n)ui.postDelayed(update,rail.tiles.size()*165L);
                }else{
                    int size=posters?12:17;
                    TextView name=write(card,i.name,8,h-(posters?24:39),w-16,posters?22:25,size,Color.WHITE,true);
                    name.setShadowLayer(d(4),0,0,Color.BLACK);
                    if(wide){
                        View track=new View(Showcase.this);track.setBackground(shape(0x77ffffff,2,0));
                        put(card,track,9,h-10,w-18,3);
                        View progress=new View(Showcase.this);progress.setBackground(shape(MINT,2,0));
                        put(card,progress,9,h-10,(int)((w-18)*pref.getLong(scope+"progress."+i.key(),0)/1000),3);
                    }
                }
                if(rail.tiles.size()>=14)break;
            }
            if(rail!=null&&more!=null)rail.end(id.equals("sports")?"Sports Mix":"View all",more);
        }
        void ensure(View v){
            if(v.getParent()==null||!(v.getParent().getParent() instanceof HorizontalScrollView))return;
            HorizontalScrollView carousel=(HorizontalScrollView)v.getParent().getParent();
            int left=v.getLeft()-dx(inset),right=v.getRight()+dx(inset);
            if(left<carousel.getScrollX())carousel.smoothScrollTo(Math.max(0,left),0);
            else if(right>carousel.getScrollX()+carousel.getWidth())carousel.smoothScrollTo(right-carousel.getWidth(),0);
            int top=carousel.getTop()-d(27),bottom=carousel.getBottom()+d(3);
            if(top<scroll.getScrollY())scroll.smoothScrollTo(0,Math.max(0,top));
            else if(bottom>scroll.getScrollY()+scroll.getHeight())scroll.smoothScrollTo(0,bottom-scroll.getHeight());
        }
        void target(View v,int row,int col,Runnable run){
            v.setFocusable(true);v.setClickable(true);v.setOnClickListener(view->run.run());
            v.setOnKeyListener((view,key,event)->{
                if(key<19||key>22)return false;
                if(event.getAction()!=KeyEvent.ACTION_DOWN)return true;
                if(key==19&&row==0){tab.requestFocus();return true;}
                int next=row+(key==19?-1:key==20?1:0);
                int pos=col+(key==21?-1:key==22?1:0);
                if(next<0||next>=rows.size()||pos<0)return true;
                ArrayList<View> r=rows.get(next);
                if(r.isEmpty())return true;
                if(next!=row){
                    int[] at=new int[2];view.getLocationOnScreen(at);
                    int center=at[0]+view.getWidth()/2,best=Integer.MAX_VALUE;
                    for(int j=0;j<r.size();j++){
                        View candidate=r.get(j);candidate.getLocationOnScreen(at);
                        int x=at[0]+candidate.getWidth()/2;
                        if(x<0||x>windowWidth)continue;
                        if(Math.abs(x-center)<best){pos=j;best=Math.abs(x-center);}
                    }
                }
                r.get(Math.min(r.size()-1,pos)).requestFocus();
                return true;
            });
        }
        final class Rail {
            final ArrayList<View> tiles=new ArrayList<>();
            final int row=rows.size(),h;
            final LinearLayout strip=new LinearLayout(Showcase.this);
            final HorizontalScrollView carousel=new HorizontalScrollView(Showcase.this);
            final FrameLayout labels=new FrameLayout(Showcase.this);
            void title(String value,int offset){
                write(labels,value,offset,0,960-offset,24,18,TEXT,true).setLetterSpacing(-.014f);
            }
            Rail(String heading,int height){
                h=height;rows.add(tiles);
                if(!heading.isEmpty()){
                    contentRows++;
                    column.addView(labels,MATCH,d(24));title(heading,inset);
                }
                carousel.setHorizontalScrollBarEnabled(false);carousel.setFocusable(false);
                carousel.setOverScrollMode(View.OVER_SCROLL_NEVER);
                carousel.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
                strip.setPadding(dx(inset),d(4),dx(inset),d(6));strip.setClipChildren(false);
                strip.setClipToPadding(false);
                carousel.addView(strip,WRAP,MATCH);column.addView(carousel,MATCH,d(h+10));
            }
            void chip(String title,String value){
                int w=Math.min(225,Math.max(44,(int)(label(title,14,TEXT,true).getPaint().measureText(title)/scale)+24));
                FrameLayout tile=tile(w,0,"filter:"+value,()->displayHome(value,"filter:"+value));
                boolean active=value.equals(filter);
                TextView text=write(tile,title,6,0,w-12,h,14,active?INK:SUB,true);
                text.setGravity(Gravity.CENTER);
                View.OnFocusChangeListener state=(v,f)->{
                    text.setTextColor(active||f?INK:SUB);
                    tile.setBackground(shape(f?MINT:active?Color.WHITE:0,14,0));
                    if(f)v.post(()->{if(page==mark&&v.isFocused())ensure(v);});
                };
                tile.setOnFocusChangeListener(state);state.onFocusChange(tile,tile.isFocused());
            }
            FrameLayout tile(int w,int tint,String key,Runnable action){
                FrameLayout tile=new FrameLayout(Showcase.this);
                GradientDrawable cover=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{tint,0xff14141b});
                cover.setCornerRadius(d(7));cover.setStroke(1,0x26ffffff);
                tile.setBackground(cover);tile.setClipToOutline(true);
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dx(w),d(h));
                lp.rightMargin=dx(gutter);
                target(tile,row,tiles.size(),action);tiles.add(tile);targets.put(key,tile);
                if(initial==null&&!key.startsWith("filter:"))initial=tile;
                tile.setOnFocusChangeListener((v,f)->{
                    tile.setForeground(f?shape(0,7,Color.WHITE):null);
                    float factor=f?1.03f:1f;v.animate().scaleX(factor).scaleY(factor).setDuration(125).start();
                    if(!f)return;
                    tile.post(()->{if(page==mark&&tile.isFocused())ensure(tile);});
                    ui.postDelayed(()->{
                        if(page!=mark||!tile.isFocused())return;
                        Object hook=tile.getTag();if(hook instanceof Runnable)((Runnable)hook).run();
                    },225);
                });
                strip.addView(tile,lp);return tile;
            }
            void end(String caption,Runnable more){
                FrameLayout tile=tile(148,0xff232831,"end:"+row,more);
                write(tile,caption+"   ›",0,0,148,h,15,MINT,true).setGravity(Gravity.CENTER);
            }
        }
    }
}
