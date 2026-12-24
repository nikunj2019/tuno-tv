package tv.indi.player;

import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.util.*;
import com.bumptech.glide.Glide;
import static tv.indi.player.Portal.*;

/** Section navigation, catalog state and portal-backed browsing for the TV remote. */
abstract class Browse extends Showcase {
    static final String HOME="home",GUIDE="guide",SEARCH="search",FAV="@favorites",ALL="*";
    static final int PANEL=0xff19191e, FAINT=0xffa9a9b4, AQUA=0xff153f40;
    static final String[] SECTIONS={HOME,LIVE,MOVIE,SERIES,GUIDE,"mix",SEARCH,"settings"};
    static final String[] LABELS={"Home","Live TV","Movies","Series","Guide","Sports Mix","Search","Settings"};
    abstract void settings();
    abstract void observe(EditText field,Runnable run);
    abstract boolean syncing();
    final Map<String,Shelf> shelves=new HashMap<>();
    Browser browser;
    Shelf origin;
    Runnable returnTo;
    final Map<String,Integer> counts=new HashMap<>();
    final Map<String,Integer> byGroup=new HashMap<>();
    final Set<String> starredIds=new HashSet<>();
    boolean pausedSync;
    abstract void retrySync();
    void catalogReset(){
        shelves.clear();counts.clear();byGroup.clear();origin=null;returnTo=null;
        pausedSync=false;starredIds.clear();indexed(channels);
    }
    void indexed(List<Item> batch){
        for(Item i:batch){
            if(starred(i))starredIds.add(i.key());
            Integer n=byGroup.get(i.categoryId);
            byGroup.put(i.categoryId,n==null?1:n+1);
        }
    }
    @Override void clear(Runnable back){
        super.clear(back);browser=null;
    }
    @Override void home(){
        release();origin=null;returnTo=null;showcase();
    }
    @Override void navigation(String active){
        final boolean home=HOME.equals(active);
        if(home){
            View gradient=new View(this);
            gradient.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0xe0000000,0x80000000,0x00000000}));
            box(layer,gradient,0,0,MATCH,85);
            homeHeader(gradient);
        }
        ImageView icon=new ImageView(this);icon.setImageResource(R.drawable.indi);box(layer,icon,28,14,34,34);
        TextView brand=text("Indi TV",64,11,86,40,22,TEXT,true);
        brand.setLetterSpacing(-.04f);
        int x=157;
        int[] widths={65,72,73,66,64,100,80,79};
        for(int n=0;n<SECTIONS.length;n++){
            String k=SECTIONS[n];boolean selected=active.equals(k);
            TextView v=button(LABELS[n],x,13,widths[n],36,()->section(k));
            v.setTextSize(0,d(15));
            v.setPadding(0,0,0,0);
            if(home&&selected)homeTab(v);
            if(home)v.setOnKeyListener((view,key,event)->{
                if(key!=KeyEvent.KEYCODE_DPAD_DOWN)return false;
                if(event.getAction()==KeyEvent.ACTION_DOWN)homeContent();
                return true;
            });
            View underline=new View(this);
            underline.setBackground(shape(MINT,2,0));
            if(selected)box(layer,underline,x+widths[n]/2-12,49,24,3);
            View.OnFocusChangeListener state=(a,f)->{
                v.setTextColor(f?INK:selected?Color.WHITE:0xffd5d5d9);
                v.setTypeface(Typeface.create(selected||f?"sans-serif":"sans-serif-medium",selected||f?Typeface.BOLD:Typeface.NORMAL));
                v.setBackground(shape(f?Color.WHITE:0,7,0));
                underline.setVisibility(f?View.INVISIBLE:View.VISIBLE);
                v.animate().scaleX(f?1.035f:1).scaleY(f?1.035f:1).setDuration(110).start();
            };
            v.setOnFocusChangeListener(state);state.onFocusChange(v,v.hasFocus());
            x+=widths[n]+7;
        }
        TextClock clock=new TextClock(this);clock.setTextColor(0xffe1e1e4);clock.setTextSize(0,d(14));
        clock.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);box(layer,clock,833,11,91,40);
    }
    @Override boolean indexedFavorite(Item i){return starredIds.contains(i.key());}
    @Override void allLive(boolean intoChannels){
        Shelf s=shelf(LIVE);
        s.change(ALL);s.groupTerm="";s.query="";s.reset();
        browse(s,intoChannels,false);
    }
    @Override void playFromHome(Item i,Runnable parent){origin=null;returnTo=parent;play(i,"");}
    @Override void section(String tab){
        if(HOME.equals(tab)){home();return;}
        if(SEARCH.equals(tab)){search(browser==null?this::home:browser::restore);return;}
        release();origin=null;returnTo=null;
        if("mix".equals(tab)){mixer();return;}
        if("settings".equals(tab)){settings();return;}
        browse(shelf(tab),false,false);
    }
    Shelf shelf(String tab){
        Shelf s=shelves.get(tab);
        if(s==null){s=new Shelf(tab);shelves.put(tab,s);}
        return s;
    }
    @Override void openGroup(String kind,String id){
        Shelf s=shelf(kind);s.change(id);s.groupTerm="";
        if(!s.query.isEmpty()){s.query="";s.reset();}
        browse(s,true,false);
    }
    @Override void switcher(){
        Shelf s=shelf(LIVE);
        if(!panes.isEmpty()&&panes.get(0).item.live()){
            Item playing=panes.get(0).item;
            if(origin==null||!origin.tab.equals(LIVE))s.change(ALL);
            s.locate(playing);
        }
        browse(s,true,panes.size()==1&&panes.get(0).item.live());
    }
    void guideList(){section(GUIDE);}
    void browse(Shelf shelf,boolean inResults,boolean preview){
        new Browser(shelf,inResults,preview).show();
    }
    @Override List<Item> channelOrder(){
        if(origin!=null&&origin.live&&!origin.entries.isEmpty())return origin.entries;
        return channels;
    }
    @Override void leavePlayback(){
        Runnable r=returnTo;
        if(origin!=null&&!panes.isEmpty())origin.locate(panes.get(0).item);
        release();returnTo=null;origin=null;
        if(r!=null)r.run();else home();
    }
    static String number(int n){return String.format(Locale.US,"%,d",n);}
    static int keyIndex(List<Item> items,Item it){
        for(int i=0;i<items.size();i++)if(items.get(i).type.equals(it.type)&&items.get(i).id.equals(it.id))return i;
        return -1;
    }
    static final class Shelf {
        final String tab;
        final boolean live,guide;
        String kind,category=ALL,query="",groupTerm="";
        final LinkedHashMap<String,String> labels=new LinkedHashMap<>();
        final ArrayList<Item> entries=new ArrayList<>();
        final Set<String> ids=new HashSet<>();
        boolean initialized,more,ready,fromShows;
        int position,first,total=-1,next=1;
        Shelf(String tab){
            this.tab=tab;guide=GUIDE.equals(tab);live=guide||LIVE.equals(tab);kind=live?LIVE:tab;
        }
        void reset(){position=first=0;entries.clear();ids.clear();total=-1;next=1;more=ready=false;}
        void change(String id){if(!category.equals(id)){category=id;query="";reset();}}
        void locate(Item item){int p=keyIndex(entries,item);if(p>=0)position=p;}
        String title(){String label=labels.get(category);return label==null?"Browse":label;}
    }
    static String initials(String name){
        String clean=name.replaceAll("[^\\p{L}\\p{N} ]"," ").trim();
        if(clean.isEmpty())return "TV";
        String[] words=clean.split(" +");
        return (words.length>1?words[0].substring(0,1)+words[1].substring(0,1):clean.substring(0,Math.min(clean.length(),3))).toUpperCase(Locale.ROOT);
    }
    int rowStep(int height,int preferred){return height/Math.max(1,Math.round((float)height/preferred));}
    StateListDrawable rowBg(int steady){
        StateListDrawable b=new StateListDrawable();
        b.addState(new int[]{android.R.attr.state_selected},shape(0xff194044,8,MINT));
        b.addState(new int[]{android.R.attr.state_pressed},shape(0xff194044,8,MINT));
        b.addState(new int[]{},shape(steady,8,0));return b;
    }
    void styleList(ListView lv){
        lv.setDivider(null);lv.setDividerHeight(0);lv.setSelector(new ColorDrawable(0));
        lv.setVerticalScrollBarEnabled(false);lv.setCacheColorHint(0);lv.setOverScrollMode(View.OVER_SCROLL_NEVER);
    }
    void ime(EditText e,View target){
        e.setOnEditorActionListener((v,id,event)->{
            ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(e.getWindowToken(),0);
            target.requestFocus();return true;
        });
    }
    TextView lines(String title,int x,int y,int w,int h,int size,int color,int max,boolean bold){
        TextView v=text(title,x,y,w,h,size,color,bold);
        v.setSingleLine(false);v.setMaxLines(max);v.setGravity(Gravity.START|Gravity.TOP);return v;
    }
    /** One displayed section. Callbacks only publish into the current screen and request. */
    final class Browser {
        final Shelf s;
        final Portal source=portal;
        final boolean preview;
        final List<String> visible=new ArrayList<>();
        final Set<String> programRequests=new HashSet<>();
        ListView rail;
        AbsListView results;
        BaseAdapter options,cards;
        TextView title,subtitle,empty,now,next,logo,station,starButton;
        ImageView art;
        EditText filter,query;
        int ticket,mark,step,railStep,cols=1;
        boolean into,loading;
        Item highlight;
        boolean retryPage;
        final List<TextView> similar=new ArrayList<>();
        TextView similarTitle;
        void message(String value){
            empty.setText(value);empty.setVisibility(value.isEmpty()?View.GONE:View.VISIBLE);
        }
        Browser(Shelf s,boolean focus,boolean preview){this.s=s;this.into=focus;this.preview=preview;}
        boolean valid(){return browser==this&&page==mark&&source==portal;}
        void restore(){browse(s,true,preview&&!panes.isEmpty());}
        void show(){
            clear(()->{
                if(preview){watching();return;}
                if(!s.query.isEmpty()){query.setText("");return;}
                if(!s.groupTerm.isEmpty()){filter.setText("");return;}
                if(results.hasFocus()){focusCategory();return;}
                home();
            });
            browser=this;mark=page;redraw=()->browse(s,results.hasFocus(),preview);
            layer.setBackgroundColor(preview?0:INK);
            if(preview)previewFrame();
            navigation(s.tab);
            int height=vh()-175;
            View ground=new View(Browse.this);ground.setBackground(shape(0xff151519,12,0));
            box(layer,ground,20,67,244,vh()-109);
            filter=input("Find a group",s.groupTerm,29,76,226);
            filter.setTextSize(0,d(15));
            rail=new ListView(Browse.this);styleList(rail);
            int railHeight=vh()-184;
            railStep=rowStep(railHeight,39);
            options=new Categories();rail.setAdapter(options);box(layer,rail,26,130,232,railHeight);
            rail.setOnItemClickListener((a,v,p,id)->{if(p>=0&&p<visible.size())activate(visible.get(p),true);});
            rail.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
                public void onNothingSelected(AdapterView<?> a){}
                public void onItemSelected(AdapterView<?> a,View v,int p,long id){
                    if(!rail.hasFocus()||p<0||p>=visible.size())return;
                    String chosen=visible.get(p);
                    ui.postDelayed(()->{if(valid()&&rail.hasFocus()&&rail.getSelectedItemPosition()==p&&p<visible.size()&&chosen.equals(visible.get(p)))activate(chosen,false);},260);
                }
            });
            rail.setOnKeyListener((v,k,e)->{
                if(k!=KeyEvent.KEYCODE_DPAD_RIGHT)return false;
                int p=rail.getSelectedItemPosition();
                if(e.getAction()==0&&p>=0&&p<visible.size())activate(visible.get(p),true);return true;
            });
            title=text("",282,67,424,33,22,TEXT,true);
            subtitle=text("",283,100,417,22,13,FAINT,false);
            query=input(s.live?"Search channels":"Search this group",s.query,711,71,224);
            query.setTextSize(0,d(15));
            if(s.live){
                ListView lv=new ListView(Browse.this);styleList(lv);results=lv;step=rowStep(height,s.guide?54:51);
                if(!s.guide)side();
            }else{
                GridView grid=new GridView(Browse.this);cols=5;
                step=height/Math.max(2,Math.round(height/192f));grid.setNumColumns(cols);
                grid.setHorizontalSpacing(dx(10));grid.setVerticalSpacing(0);
                grid.setSelector(new ColorDrawable(0));grid.setVerticalScrollBarEnabled(false);
                grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);results=grid;
            }
            int w=s.live&&!s.guide?390:653;
            cards=new Content();results.setAdapter(cards);
            box(layer,results,282,123,w,height);
            results.getLayoutParams().height=d(step)*Math.max(1,Math.round((float)height/step));
            rail.getLayoutParams().height=d(railStep)*Math.max(1,Math.round((float)railHeight/railStep));
            empty=lines("",291,155,w-25,114,16,SUB,4,false);
            empty.setVisibility(View.GONE);
            empty.setOnClickListener(v->{if(!loading){if(!s.initialized)loadGroups();else reload();}});
            subtitle.setOnClickListener(v->retryFailed());
            subtitle.setOnFocusChangeListener((v,f)->v.setBackground(shape(f?AQUA:0,6,f?MINT:0)));
            results.setOnItemClickListener((a,v,p,id)->choose(p));
            results.setOnItemLongClickListener((a,v,p,id)->{
                if(valid())search(this::restore);return true;
            });
            results.setOnKeyListener((v,k,e)->{
                int p=results.getSelectedItemPosition();
                if(k==KeyEvent.KEYCODE_DPAD_LEFT&&(s.live||p%cols==0)){
                    if(e.getAction()==0)focusCategory();return true;
                }
                if(k==82&&s.live&&p>=0&&p<s.entries.size()){
                    if(e.getAction()==0&&e.getRepeatCount()==0)favorite(s.entries.get(p));return true;
                }
                if(k==20&&e.getAction()==0&&p>=s.entries.size()-cols&&s.more&&!loading)fetch();
                return false;
            });
            results.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
                public void onNothingSelected(AdapterView<?> a){}
                public void onItemSelected(AdapterView<?> a,View v,int p,long id){
                    if(p<0||p>=s.entries.size())return;
                    s.position=p;updateSide(s.entries.get(p));
                }
            });
            results.setOnScrollListener(new AbsListView.OnScrollListener(){
                public void onScrollStateChanged(AbsListView v,int state){}
                public void onScroll(AbsListView v,int first,int n,int count){
                    if(!valid()||n==0||count==0)return;
                    s.first=first;
                    if(first+n>=count-cols&&s.more&&!loading)ui.post(()->{if(valid()&&s.more&&!loading)fetch();});
                    if(s.live)ui.postDelayed(()->{
                        if(!valid()||results.getFirstVisiblePosition()!=first)return;
                        for(int p=first;p<Math.min(s.entries.size(),first+n);p++){
                            Item i=s.entries.get(p);
                            if(!i.guideFresh()&&(i.now.isEmpty()||s.guide)&&programRequests.add(i.key()))
                                epg(i,()->{if(valid()){cards.notifyDataSetChanged();if(i==highlight)updateSide(i);}});
                        }
                    },280);
                }
            });
            ime(filter,rail);ime(query,results);
            observe(filter,()->{s.groupTerm=filter.getText().toString().trim();filterRail();});
            observe(query,()->{
                String term=query.getText().toString().trim();
                if(s.query.equals(term))return;
                s.query=term;int job=++ticket;
                s.reset();loading=false;cards.notifyDataSetChanged();message("Searching…");updateSide(null);
                ui.postDelayed(()->{if(valid()&&ticket==job&&s.initialized)reload();},220);
            });
            if(s.live)keys("←","Groups","→","Channels","OK","Watch","Menu","Favorite","Hold OK","Search");
            else keys("←","Groups","OK","Details","Hold OK","Search","Back","Return");
            if(s.initialized)loaded();
            else if(s.live){s.labels.put(ALL,"All channels");s.labels.put(FAV,"Favorites");s.labels.putAll(source.groups);loaded();}
            else loadGroups();
        }
        void previewFrame(){
            Pane pane=panes.get(0);
            FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(dx(246),d(139));
            lp.leftMargin=dx(689);lp.topMargin=d(129);pane.frame.setLayoutParams(lp);
            pane.applyFit(false);pane.frame.setVisibility(View.VISIBLE);
            for(int[] r:new int[][]{{0,0,960,129},{0,129,689,139},{935,129,25,139},{0,268,960,vh()-268}}){
                View b=new View(Browse.this);b.setBackgroundColor(INK);box(layer,b,r[0],r[1],r[2],r[3]);
            }
        }
        void loadGroups(){
            title.setText(s.tab.equals(MOVIE)?"Movies":"Series");message("Loading groups…");
            pool.execute(()->{
                try{
                    Map<String,String> data;
                    boolean fallback=false;
                    try{data=source.categories(s.tab);}
                    catch(Exception e){if(!SERIES.equals(s.tab))throw e;data=Collections.emptyMap();}
                    if(data.isEmpty()&&SERIES.equals(s.tab)){
                        Map<String,String> shows=new LinkedHashMap<>();
                        for(Map.Entry<String,String> row:source.categories(MOVIE).entrySet()){
                            String label=row.getValue().toUpperCase(Locale.ROOT);
                            if(label.contains("SERIES")||label.contains("TV SHOW")||label.contains("SERIAL"))shows.put(row.getKey(),row.getValue());
                        }
                        if(!shows.isEmpty()){data=shows;fallback=true;}
                    }
                    Map<String,String> map=data;boolean viaMovies=fallback;
                    later(mark,()->{
                        s.fromShows=viaMovies;
                        if(viaMovies)s.kind=MOVIE;else s.labels.put(ALL,s.tab.equals(MOVIE)?"All movies":"All series");
                        s.labels.putAll(map);loaded();
                    });
                }catch(Exception e){later(mark,()->{message("Groups unavailable. Select to retry.");empty.setFocusable(true);empty.requestFocus();});}
            });
        }
        void loaded(){
            s.initialized=true;
            if(!s.labels.containsKey(s.category))s.change(s.labels.keySet().iterator().next());
            filterRail();
            if(!into&&!filter.hasFocus()&&!query.hasFocus())rail.requestFocus();
            if(s.ready&&!local()){render(true);}else reload();
        }
        void filterRail(){
            visible.clear();
            String term=s.groupTerm.toLowerCase(Locale.ROOT);
            for(Map.Entry<String,String> g:s.labels.entrySet())if(g.getValue().toLowerCase(Locale.ROOT).contains(term))visible.add(g.getKey());
            options.notifyDataSetChanged();
            rail.setSelection(Math.max(0,visible.indexOf(s.category)));
            if(visible.isEmpty()){subtitle.setText("No groups found");}
            else if(s.initialized)status();
        }
        void focusCategory(){
            rail.requestFocus();
            int p=visible.indexOf(s.category);
            if(p>=0)rail.setSelection(p);
        }
        void focusItems(int p){
            // An explicit category click commits to the list. Exit touch mode
            // here so the first remote key acts on the highlighted item.
            if(results.isInTouchMode())results.requestFocusFromTouch();
            else results.requestFocus();
            results.setSelection(p);
            into=false;
        }
        void activate(String id,boolean enter){
            into=enter;
            if(retryPage&&id.equals(s.category)&&enter){retryFailed();return;}
            if(!id.equals(s.category)){
                s.change(id);query.setText("");options.notifyDataSetChanged();reload();
            }else if(enter&&!s.entries.isEmpty()){focusItems(s.position);}
            else if(enter&&!loading)reload();
        }
        boolean local(){return s.live&&(ALL.equals(s.category)||FAV.equals(s.category)||(!syncing()&&byGroup.containsKey(s.category)));}
        void reload(){
            ticket++;loading=false;retryPage=false;s.more=false;
            if(local()){localList(true);return;}
            s.reset();cards.notifyDataSetChanged();updateSide(null);fetch();
        }
        void localList(boolean restore){
            s.entries.clear();
            for(Item i:channels){
                if(!ALL.equals(s.category)&&!(FAV.equals(s.category)?starred(i):s.category.equals(i.categoryId)))continue;
                if(s.query.isEmpty()||i.matches(s.query))s.entries.add(i);
            }
            s.total=s.entries.size();s.ready=true;render(restore);
        }
        void appended(List<Item> batch){
            options.notifyDataSetChanged();
            if(!s.initialized)return;
            status();
            if(ALL.equals(s.category)||FAV.equals(s.category)){
                if(s.live)localList(false);
            }else if(s.live&&!syncing()&&!loading&&byGroup.containsKey(s.category)){
                Item i=s.position<s.entries.size()?s.entries.get(s.position):null;
                s.more=false;localList(false);if(i!=null){s.locate(i);results.setSelection(s.position);}
            }
        }
        void fetch(){
            if(loading)return;
            loading=true;retryPage=false;int version=++ticket,n=s.next;
            String group=s.category,kind=s.kind,q=s.query;
            status();if(s.entries.isEmpty())message("Loading…");
            pool.execute(()->{
                try{
                    Portal.Page batch=source.listing(kind,group,q,n);
                    later(mark,()->{
                        if(ticket!=version)return;
                        loading=false;int added=0;
                        for(Item i:batch.items)if(s.ids.add(i.key())){s.entries.add(i);added++;}
                        s.next=n+1;s.total=batch.total;s.ready=true;
                        s.more=batch.hasMore&&added>0;
                        if(q.isEmpty()&&s.total>=0)counts.put(kind+group,s.total);
                        render(n==1);
                    });
                }catch(Exception ex){
                    later(mark,()->{
                        if(ticket!=version)return;
                        loading=false;s.more=false;retryPage=true;s.ready=false;status();
                        if(s.entries.isEmpty())message("Couldn’t load this group. Select it again to retry.");
                        else subtitle.setText("Select to retry loading more");
                    });
                }
            });
        }
        void render(boolean restore){
            status();cards.notifyDataSetChanged();options.notifyDataSetChanged();
            if(s.entries.isEmpty()){
                message(!s.query.isEmpty()?"No matches in this group":FAV.equals(s.category)?"Press Menu on a channel to add it here.":"No available titles in this group.");
                updateSide(null);return;
            }
            message("");
            if(restore){
                int p=Math.min(s.entries.size()-1,s.position);
                if(into)focusItems(p);else results.setSelection(p);
                updateSide(s.entries.get(p));
            }else if(highlight==null)updateSide(s.entries.get(0));
        }
        void retryFailed(){
            if(retryPage&&!loading)fetch();
            else if(pausedSync&&s.live){retrySync();status();}
        }
        void status(){
            title.setText(s.title());
            String noun=s.live?"channels":s.tab.equals(MOVIE)?"titles":"shows";
            String count=number(s.total>=0?s.total:s.entries.size());
            String copy=loading&&s.entries.isEmpty()?"Loading…":count+" "+(s.query.isEmpty()?noun:"matches");
            if(s.live&&syncing()&&ALL.equals(s.category))copy+=" loaded";
            else if(s.fromShows)copy+="    •    From Video Club";
            if(s.guide)copy+="    •    Now and next";
            if(s.live&&pausedSync)copy+="    •    Sync paused. Select to retry";
            subtitle.setFocusable(retryPage||s.live&&pausedSync);
            subtitle.setText(retryPage?"Select to retry loading more":copy);
        }
        void choose(int p){
            if(p<0||p>=s.entries.size())return;
            Item i=s.entries.get(p);s.position=p;origin=s;
            returnTo=()->browse(s,true,false);
            if(i.live()){
                if(preview&&i.key().equals(panes.get(0).item.key()))watching();else play(i,"");
            }else details(i,returnTo);
        }
        void favorite(Item i){
            star(i);
            if(FAV.equals(s.category))localList(false);
            cards.notifyDataSetChanged();options.notifyDataSetChanged();updateSide(FAV.equals(s.category)&&!s.entries.contains(i)?null:i);
        }
        void side(){
            if(!preview){
                logo=text("",689,129,246,139,49,TEXT,true);logo.setGravity(Gravity.CENTER);
                art=new ImageView(Browse.this);art.setScaleType(ImageView.ScaleType.FIT_CENTER);
                art.setPadding(d(22),d(15),d(22),d(15));box(layer,art,689,129,246,139);
            }else{
                View hit=new View(Browse.this);box(layer,hit,689,129,246,139);
                hit.setOnClickListener(v->watching());hit.setFocusable(false);
                TextView playing=text("  PLAYING    "+panes.get(0).item.name,690,243,244,25,12,TEXT,true);
                playing.setBackgroundColor(0xaf070e18);playing.setOnClickListener(v->watching());
            }
            station=text("",689,280,246,28,18,TEXT,true);
            now=lines("",689,315,246,57,15,MINT,3,true);
            next=lines("",689,379,246,54,14,SUB,3,false);
            int room=(vh()-557)/48;
            if(room>0){
                similarTitle=text("More in this group",689,506,246,29,15,TEXT,true);
                for(int j=0;j<Math.min(room,8);j++){
                    TextView b=button("",689,542+48*j,246,41,()->{});
                    b.setGravity(Gravity.CENTER_VERTICAL);b.setPadding(d(12),0,d(8),0);
                    b.setTextSize(0,d(14));
                    b.setOnClickListener(v->{if(v.getTag() instanceof Integer)choose((Integer)v.getTag());});
                    similar.add(b);
                }
            }
            starButton=button("☆   Favorite",689,445,246,40,()->{if(highlight!=null)favorite(highlight);});
        }
        void updateSide(Item i){
            if(station==null)return;
            highlight=i;station.setText(i==null?"":i.name);
            now.setText(i==null?"":i.now.isEmpty()?i.group:"Now    "+i.now);
            next.setText(i==null?"":i.next.isEmpty()?(i.now.isEmpty()?"":i.group):"Next    "+i.next);
            starButton.setVisibility(i==null?View.INVISIBLE:View.VISIBLE);
            if(similarTitle!=null){
                int n=0;
                if(i!=null)for(int ix=0;ix<s.entries.size()&&n<similar.size();ix++){
                    Item other=s.entries.get(ix);
                    if(!i.categoryId.equals(other.categoryId)||i.equals(other))continue;
                    TextView b=similar.get(n++);b.setVisibility(View.VISIBLE);
                    b.setText(other.num+"    "+other.name);b.setTag(ix);
                }
                similarTitle.setVisibility(n==0?View.INVISIBLE:View.VISIBLE);
                while(n<similar.size())similar.get(n++).setVisibility(View.INVISIBLE);
            }
            if(i==null){if(logo!=null){logo.setVisibility(View.INVISIBLE);art.setVisibility(View.INVISIBLE);}return;}
            starButton.setText(starred(i)?"★   In favorites":"☆   Add to favorites");
            if(logo!=null){
                logo.setVisibility(View.VISIBLE);art.setVisibility(View.VISIBLE);
                int[] tones={0xff16576a,0xff24366a,0xff472e68,0xff7b3d3a,0xff135552};
                GradientDrawable g=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{tones[(i.name.hashCode()&0x7fffffff)%tones.length],0xff19191e});g.setCornerRadius(d(12));logo.setBackground(g);
                logo.setText(initials(i.name));Glide.with(Browse.this).clear(art);art.setImageDrawable(null);
                if(!i.art.isEmpty()){
                    Glide.with(Browse.this).load(i.art).fitCenter().into(
                        new com.bumptech.glide.request.target.DrawableImageViewTarget(art){
                            @Override protected void setResource(Drawable d){
                                super.setResource(d);
                                if(d!=null&&valid()&&i==highlight)logo.setText("");
                            }
                        });
                }
            }
            if(!i.guideFresh()&&programRequests.add(i.key()))ui.postDelayed(()->{
                if(valid()&&highlight==i)epg(i,()->{if(valid()&&i==highlight){updateSide(i);cards.notifyDataSetChanged();}});
                else programRequests.remove(i.key());
            },200);
        }
        final class Categories extends BaseAdapter {
            public int getCount(){return visible.size();}
            public String getItem(int p){return visible.get(p);}
            public long getItemId(int p){return p;}
            public View getView(int p,View old,ViewGroup parent){
                String id=getItem(p);boolean active=s.category.equals(id);
                LinearLayout r=(LinearLayout)old;
                if(r==null){
                    r=new LinearLayout(Browse.this);r.setGravity(Gravity.CENTER_VERTICAL);
                    r.setPadding(d(9),0,d(9),0);
                    r.setLayoutParams(new AbsListView.LayoutParams(MATCH,d(railStep)));
                    r.addView(label("",14,TEXT,true),new LinearLayout.LayoutParams(0,MATCH,1));
                    TextView t=label("",12,SUB,false);t.setGravity(Gravity.CENTER);r.addView(t,WRAP,d(23));
                }
                r.setBackground(rowBg(active?AQUA:0));
                TextView name=(TextView)r.getChildAt(0),count=(TextView)r.getChildAt(1);
                String value=s.labels.get(id);name.setText(value);
                name.setTextColor(active?MINT:0xffd6dfeb);name.setTypeface(Typeface.create("sans-serif",active?Typeface.BOLD:Typeface.NORMAL));
                if(value.length()>19){name.setSingleLine(false);name.setMaxLines(2);name.setTextSize(0,d(13));}
                else{name.setSingleLine(true);name.setTextSize(0,d(14));}
                Integer n=counts.get(s.kind+id);
                if(s.live){
                    if(FAV.equals(id))n=starredIds.size();
                    else if(!syncing())n=ALL.equals(id)?Integer.valueOf(channels.size()):byGroup.get(id);
                }
                count.setText(n==null?"":"  "+number(n));count.setTextColor(active?MINT:FAINT);
                return r;
            }
        }
        final class Content extends BaseAdapter{
            public int getCount(){return s.entries.size();}
            public Item getItem(int p){return s.entries.get(p);}
            public long getItemId(int p){return p;}
            public View getView(int p,View old,ViewGroup parent){
                Item i=getItem(p);
                if(!s.live){
                    FrameLayout tile=(FrameLayout)old;
                    if(tile==null){
                        tile=new FrameLayout(Browse.this);
                        tile.setLayoutParams(new AbsListView.LayoutParams(MATCH,d(step)));
                        tile.setPadding(d(4),d(4),d(4),d(4));
                        tile.setBackground(rowBg(PANEL));
                        TextView mask=label("",15,SUB,true);
                        mask.setGravity(Gravity.CENTER);mask.setSingleLine(false);mask.setMaxLines(4);
                        mask.setPadding(d(9),0,d(9),0);
                        tile.addView(mask,MATCH,d(step-45));
                        ImageView image=new ImageView(Browse.this);
                        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                        image.setBackground(shape(0x01000000,7,0));image.setClipToOutline(true);
                        tile.addView(image,MATCH,d(step-45));
                        TextView caption=label("",13,TEXT,true);caption.setSingleLine(false);caption.setMaxLines(2);
                        caption.setPadding(d(4),0,d(4),0);
                        tile.addView(caption,new FrameLayout.LayoutParams(MATCH,d(35),Gravity.BOTTOM));
                    }
                    TextView mask=(TextView)tile.getChildAt(0);mask.setText(i.name);
                    GradientDrawable fallback=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{0xff283b59,0xff122032});
                    fallback.setCornerRadius(d(6));mask.setBackground(fallback);
                    ImageView image=(ImageView)tile.getChildAt(1);
                    if(i.art.isEmpty()){Glide.with(Browse.this).clear(image);image.setImageDrawable(null);}
                    else Glide.with(Browse.this).load(i.art).centerCrop().into(image);
                    ((TextView)tile.getChildAt(2)).setText(i.name);
                    return tile;
                }
                LinearLayout row=(LinearLayout)old;
                if(row==null){
                    row=new LinearLayout(Browse.this);row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setLayoutParams(new AbsListView.LayoutParams(MATCH,d(step)));
                    row.setPadding(d(10),0,d(10),0);
                    row.addView(label("",13,MINT,true),dx(54),MATCH);
                    LinearLayout body=new LinearLayout(Browse.this);body.setOrientation(LinearLayout.VERTICAL);
                    body.setGravity(Gravity.CENTER_VERTICAL);
                    body.addView(label("",16,TEXT,true),MATCH,d(22));
                    body.addView(label("",13,FAINT,false),MATCH,d(19));
                    row.addView(body,new LinearLayout.LayoutParams(0,MATCH,1));
                    if(s.guide){
                        for(int j=0;j<2;j++){
                            TextView v=label("",14,j==0?MINT:SUB,false);v.setSingleLine(false);v.setMaxLines(2);
                            v.setPadding(d(6),0,0,0);row.addView(v,new LinearLayout.LayoutParams(0,MATCH,1));
                        }
                    }
                }
                row.setBackground(rowBg(p%2==0?PANEL:0xff111115));
                TextView no=(TextView)row.getChildAt(0);
                no.setText((starred(i)?"★ ":"")+i.num);
                LinearLayout body=(LinearLayout)row.getChildAt(1);
                ((TextView)body.getChildAt(0)).setText(i.name);
                ((TextView)body.getChildAt(1)).setText(s.guide||i.now.isEmpty()?i.group:(ALL.equals(s.category)?i.group+"    ·    ":"")+i.now);
                if(s.guide){
                    ((TextView)row.getChildAt(2)).setText(i.now.isEmpty()?"—":i.now);
                    ((TextView)row.getChildAt(3)).setText(i.next.isEmpty()?"—":i.next);
                }
                return row;
            }
        }
    }
}
