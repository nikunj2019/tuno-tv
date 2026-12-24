package tv.indi.player;

import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;
import com.bumptech.glide.Glide;
import java.util.*;
import java.util.List;
import static tv.indi.player.Portal.*;

/** A content-first, scrollable home with the same focus order on remote and touch. */
abstract class Showcase extends Playback {
    abstract void navigation(String tab);
    abstract void section(String tab);
    abstract void details(Item i,Runnable parent);
    abstract Item last();
    abstract boolean starred(Item i);
    abstract void epg(Item i,Runnable done);
    abstract void openGroup(String kind,String id);

    private static final int[] TINT={0xff164b55,0xff243d63,0xff423562,0xff592e43,0xff294c45,0xff54442c};
    private HomePage showcasePage;
    private Portal shelfOwner;
    private long shelfTime;
    private List<Item> moviesHome,seriesHome;
    private String seriesCategory;

    @Override void clear(Runnable b){
        if(showcasePage!=null)showcasePage.dispose();
        super.clear(b);showcasePage=null;
    }

    abstract void allLive(boolean channels);
    abstract boolean indexedFavorite(Item item);
    abstract void playFromHome(Item item,Runnable parent);
    private static final class Resume {
        final Portal owner;
        final Item feature;
        final List<Item> lineup;
        final String section,key;
        Resume(Portal p,Item hero,List<Item> items,String rail,String id){
            owner=p;feature=hero;lineup=new ArrayList<>(items);section=rail;key=id;
        }
    }
    private Resume returning;
    void homeTab(View v){if(showcasePage!=null)showcasePage.tab=v;}
    void homeHeader(View v){if(showcasePage!=null)showcasePage.header=v;}
    void homeContent(){if(showcasePage!=null)showcasePage.watch.requestFocus();}
    void showcase(){
        clear(this::finish);layer.setBackgroundColor(INK);redraw=this::home;
        HomePage h=new HomePage();
        showcasePage=h;returning=null;
        back=()->{
            if(h.scroll.getScrollY()>d(4)||!h.actions.contains(getCurrentFocus())){
                h.watch.requestFocusFromTouch();h.scroll.smoothScrollTo(0,0);
            }else finish();
        };
        h.render();
        navigation("home");
        h.watch.requestFocusFromTouch();
        h.restore();
    }
    void refreshShowcase(){
        HomePage h=showcasePage;
        if(h!=null&&h.mark==page&&h.source==portal)h.refresh();
    }

    // Category illustrations are local. Channel names, guide, station logos
    // and catalog posters always come from the active portal.
    private static int backdrop(Item i){
        String g=(i.name+" "+i.group).toUpperCase(Locale.ROOT);
        if(g.contains("NEWS")||g.contains("CNBC")||g.contains("CNN")||g.contains("WEATHER"))return R.drawable.world;
        if(g.contains("CRICKET")||g.contains("WILLOW")||g.contains("IPL "))return R.drawable.cricket;
        if(g.contains("MOVIE")||g.contains("CINEMA")||g.contains("DRAMA")||g.contains("SERIES")||g.contains("FILM"))return R.drawable.stories;
        if(g.contains("TRAVEL")||g.contains("NATURE")||g.contains("DISCOVERY"))return R.drawable.hills;
        return R.drawable.cinema;
    }
    private static boolean featuredGroup(String name){
        String g=name.toUpperCase(Locale.ROOT);
        return !(g.contains("ADULT")||g.contains("XXX")||g.contains("18+"));
    }

    private final class HomePage {
        final int mark=page;
        final Portal source=portal;
        final ScrollView scroll=new ScrollView(Showcase.this);
        final LinearLayout column=new LinearLayout(Showcase.this);
        final FrameLayout stage=new FrameLayout(Showcase.this);
        final ArrayList<ArrayList<View>> rows=new ArrayList<>();
        final ArrayList<View> actions=new ArrayList<>();
        final List<Item> lineup=new ArrayList<>();
        final Set<String> requested=new HashSet<>();
        final int height=298+Math.min(80,Math.max(0,vh()-540)/4);
        final int inset=38,gutter=10;
        TextView watch,title,eyebrow,description;
        ImageView scenic;
        View tab,header;
        Item feature,displayed;
        Rail live;
        boolean cardsVisited;
        Resume resume=returning!=null&&returning.owner==source?returning:null;
        View pendingFocus;
        int background;

        final Runnable guideTick=new Runnable(){
            public void run(){
                if(page!=mark||source.closed)return;
                if(displayed!=null&&!displayed.guideFresh()){
                    Item shown=displayed;
                    epg(shown,()->{if(shown==displayed)description.setText(program(shown));});
                }
                ui.postDelayed(this,60000);
            }
        };
        void releaseArt(View v){
            if(v instanceof ImageView&&v!=scenic)Glide.with(Showcase.this).clear((ImageView)v);
            else if(v instanceof ViewGroup){
                ViewGroup group=(ViewGroup)v;
                for(int i=0;i<group.getChildCount();i++)releaseArt(group.getChildAt(i));
            }
        }
        void dispose(){
            ui.removeCallbacks(guideTick);
            scenic.animate().cancel();scenic.setImageDrawable(null);
            releaseArt(column);
        }
        void render(){
            scroll.setVerticalScrollBarEnabled(false);
            scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
            scroll.setFillViewport(true);scroll.setFocusable(false);
            scroll.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
            column.setOrientation(LinearLayout.VERTICAL);
            column.setPadding(0,0,0,d(34));column.setClipChildren(false);
            scroll.addView(column,MATCH,WRAP);
            box(layer,scroll,0,0,MATCH,MATCH);
            scroll.setOnScrollChangeListener((v,x,y,oldX,oldY)->{
                if(header==null)return;
                if(y>d(20)&&oldY<=d(20))header.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{INK,INK,INK,0xf70b0b0e,0}));
                if(y<=d(20)&&oldY>d(20))header.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0xe0000000,0x80000000,0}));
            });
            LinearLayout.LayoutParams banner=new LinearLayout.LayoutParams(MATCH,d(height+50));
            banner.bottomMargin=-d(50);column.addView(stage,banner);
            rows.add(actions);hero();
            live=new Rail("Live now",96);
            refresh();quickGroups();
            if(shelfOwner==source&&moviesHome!=null&&android.os.SystemClock.elapsedRealtime()-shelfTime<180000)loadPosters();
            else ui.postDelayed(()->{if(mark==page)loadPosters();},180);
            ui.postDelayed(guideTick,60000);
        }
        Runnable returnHere(String rail,Item item){
            Resume saved=new Resume(source,feature,lineup,rail,item.key());
            return ()->{returning=saved;home();};
        }
        void bookmark(String rail,Item i,View tile){
            if(resume!=null&&resume.section.equals(rail)&&resume.key.equals(i.key()))pendingFocus=tile;
        }
        void restore(){
            if(pendingFocus==null)return;
            View target=pendingFocus;pendingFocus=null;resume=null;
            scroll.post(()->{
                if(mark==page&&watch.isFocused()&&!cardsVisited)target.requestFocusFromTouch();
            });
        }
        void put(FrameLayout host,View child,int x,int y,int w,int h){
            FrameLayout.LayoutParams l=new FrameLayout.LayoutParams(w<0?w:dx(w),h<0?h:d(h));
            l.leftMargin=dx(x);l.topMargin=d(y);host.addView(child,l);
        }
        TextView write(FrameLayout host,String value,int x,int y,int w,int h,int size,int color,boolean bold){
            TextView t=label(value,size,color,bold);put(host,t,x,y,w,h);return t;
        }
        void shade(FrameLayout host,GradientDrawable.Orientation dir,int... stops){
            View v=new View(Showcase.this);v.setBackground(new GradientDrawable(dir,stops));
            host.addView(v,MATCH,MATCH);
        }
        GradientDrawable cover(int tint){
            GradientDrawable g=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{tint,0xff1b1b22});
            g.setCornerRadius(d(7));g.setStroke(Math.max(1,d(1)),0x16ffffff);return g;
        }
        void hero(){
            scenic=new ImageView(Showcase.this);
            scenic.setScaleType(ImageView.ScaleType.MATRIX);stage.addView(scenic,MATCH,MATCH);
            shade(stage,GradientDrawable.Orientation.LEFT_RIGHT,0xed08080a,0xc108080a,0x5408080a,0x0308080a,0x0008080a);
            shade(stage,GradientDrawable.Orientation.TOP_BOTTOM,0x18000000,0,0,0,0x210b0b0e,0xac0b0b0e,INK);
            int y=89+(height-298)/2;
            TextView liveBadge=write(stage,"LIVE",inset,y,43,19,11,Color.WHITE,true);
            liveBadge.setLetterSpacing(.08f);liveBadge.setGravity(Gravity.CENTER);
            liveBadge.setBackground(shape(0xffcf233b,4,0));
            eyebrow=write(stage,"",inset+55,y-2,475,23,13,0xfff0f0f4,true);
            eyebrow.setLetterSpacing(.095f);
            title=write(stage,"",inset-2,y+24,521,74,52,Color.WHITE,true);
            title.setLetterSpacing(-.034f);title.setTypeface(Typeface.create("sans-serif-black",Typeface.NORMAL));
            description=write(stage,"",inset,y+100,514,28,17,0xffe6e6ea,false);
            watch=action("Watch live",inset,y+144,147,0,()->{if(feature!=null)play(feature,"");else section(LIVE);});
            action("Sports Mix",inset+158,y+144,145,1,()->section("mix"));
            action("Guide",inset+314,y+144,104,2,()->section("guide"));
        }
        void feature(Item item){
            if(item==null)return;
            displayed=item;int res=backdrop(item);
            if(background!=res){
                scenic.setImageResource(res);
                float w=scenic.getDrawable().getIntrinsicWidth(),h=scenic.getDrawable().getIntrinsicHeight();
                float ratio=Math.max(dx(910)/w,d(height+50)/h);
                Matrix m=new Matrix();m.setScale(ratio,ratio);
                m.postTranslate(dx(960)-w*ratio,(d(height+50)-h*ratio)*(res==R.drawable.cricket?.26f:.17f));
                scenic.setImageMatrix(m);
                if(background!=0){scenic.setAlpha(.52f);scenic.animate().alpha(1f).setDuration(205).start();}
                background=res;
            }
            eyebrow.setText(item.group.toUpperCase(Locale.ROOT));
            title.setText(item.name);
            int size=52;
            for(;size>33;size-=2){
                title.setTextSize(0,d(size));
                if(title.getPaint().measureText(item.name)<dx(512))break;
            }
            boolean wrap=size<34;
            title.setSingleLine(!wrap);
            if(wrap){title.setMaxLines(2);title.setTextSize(0,d(29));}
            description.setText(program(item));
            if(!item.guideFresh()&&requested.add(item.key()))epg(item,()->{
                requested.remove(item.key());if(item==displayed)description.setText(program(item));
            });
        }
        String program(Item item){
            String channel=item.num.isEmpty()?"":"Channel "+item.num;
            if(item.now.isEmpty())return channel;
            return channel.isEmpty()?item.now:channel+"    •    "+item.now;
        }
        TextView action(String name,int x,int y,int w,int glyph,Runnable run){
            TextView t=write(stage,name,x,y,w,43,16,TEXT,true);
            t.setGravity(Gravity.CENTER);t.setPadding(d(23),0,0,0);
            View icon=new View(Showcase.this){
                final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
                final Path triangle=new Path();
                @Override protected void onDraw(Canvas c){
                    c.scale(getWidth()/20f,getHeight()/20f);
                    pen.setColor(t.getCurrentTextColor());
                    if(glyph==0){
                        triangle.rewind();triangle.moveTo(4,1);triangle.lineTo(18,10);triangle.lineTo(4,19);triangle.close();c.drawPath(triangle,pen);
                    }else if(glyph==1){
                        for(int i=0;i<4;i++){int a=1+10*(i%2),b=1+10*(i/2);c.drawRoundRect(a,b,a+8,b+8,1.4f,1.4f,pen);}
                    }else for(int i=0;i<3;i++){c.drawCircle(2,4+6*i,1.4f,pen);c.drawRoundRect(6,3+6*i,19,5+6*i,1,1,pen);}
                }
            };
            put(stage,icon,x+(glyph==2?14:18),y+12,19,19);
            actions.add(t);target(t,0,actions.size()-1,run);
            View.OnFocusChangeListener state=(v,focused)->{
                t.setBackground(shape(focused?Color.WHITE:glyph==0?0xffd0d0d4:0xbf39393f,6,0));
                t.setTextColor(focused||glyph==0?INK:Color.WHITE);icon.invalidate();
                if(focused){scroll.smoothScrollTo(0,0);if(displayed!=feature)feature(feature);}
                if(focused)t.setBackground(shape(Color.WHITE,6,MINT));
                animateTile(t,focused);
            };
            t.setOnFocusChangeListener(state);state.onFocusChange(t,false);
            return t;
        }
        void refresh(){
            if(channels.isEmpty()||cardsVisited)return;
            if(resume!=null){
                feature=resume.feature;lineup.clear();lineup.addAll(resume.lineup);
            }else{
                if(feature==null){
                    feature=last();
                    if(feature!=null&&!featuredGroup(feature.group))feature=null;
                    if(feature==null)for(Item i:channels)if(indexedFavorite(i)&&featuredGroup(i.group)){feature=i;break;}
                    if(feature==null)for(Item i:channels)if(backdrop(i)==R.drawable.cricket&&featuredGroup(i.group)){feature=i;break;}
                    if(feature==null)for(Item i:channels)if(featuredGroup(i.group)){feature=i;break;}
                    if(feature==null){
                        title.setText("Live TV");description.setText("Browse your channel groups");
                        live.clearCards();live.end("All channels",()->allLive(true));return;
                    }
                }
                LinkedHashMap<String,Item> picks=new LinkedHashMap<>();
                HashSet<String> groups=new HashSet<>();
                for(Item i:channels){
                    if(picks.size()>=5)break;
                    if(!i.equals(feature)&&indexedFavorite(i)&&featuredGroup(i.group))picks.put(i.key(),i);
                }
                for(Item i:channels){
                    if(picks.size()>=14)break;
                    if(i.equals(feature)||!featuredGroup(i.group)||!groups.add(i.categoryId))continue;
                    picks.put(i.key(),i);
                }
                for(Item i:channels){
                    if(picks.size()>=14)break;
                    if(!i.equals(feature)&&featuredGroup(i.group))picks.put(i.key(),i);
                }
                if(picks.isEmpty())picks.put(feature.key(),feature);
                lineup.clear();lineup.addAll(picks.values());
            }
            feature(feature);
            live.clearCards();
            for(Item i:lineup)liveChannel(i);
            live.end("All channels",()->allLive(true));
        }
        void liveChannel(Item i){
            int index=live.tiles.size();
            int w=169;
            FrameLayout card=live.tile(w,TINT[index%TINT.length],()->playFromHome(i,returnHere("live",i)));
            bookmark("live",i,card);
            card.setContentDescription(i.name+"   "+i.group);
            ImageView art=new ImageView(Showcase.this);art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            put(card,art,0,0,w,96);
            int backdrop=backdrop(i);
            if(backdrop==R.drawable.cinema){
                int[] generic={R.drawable.stories,R.drawable.cinema,R.drawable.hills};
                backdrop=generic[(index+2)%generic.length];
            }
            Glide.with(Showcase.this).load(backdrop).centerCrop().into(art);
            shade(card,GradientDrawable.Orientation.TOP_BOTTOM,0x44000000,0x0d000000,0x8d000000,0xee060609);
            if(!i.art.isEmpty()){
                ImageView icon=new ImageView(Showcase.this);icon.setScaleType(ImageView.ScaleType.FIT_START);
                put(card,icon,11,9,62,30);
                Glide.with(Showcase.this).load(i.art).fitCenter().into(icon);
            }
            TextView id=write(card,(starred(i)?"★  ":"")+i.num,82,7,76,19,12,Color.WHITE,true);
            id.setShadowLayer(d(4),0,d(1),Color.BLACK);id.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
            TextView name=write(card,i.name,10,47,w-19,24,16,Color.WHITE,true);
            name.setShadowLayer(d(3),0,d(1),Color.BLACK);
            TextView subtitle=write(card,i.now.isEmpty()?i.group:i.now,10,69,w-19,20,13,0xffdddddf,false);
            Runnable update=()->{
                if(page!=mark||card.getParent()==null||i.guideFresh()||!requested.add(i.key()))return;
                epg(i,()->{
                    requested.remove(i.key());
                    if(!i.now.isEmpty())subtitle.setText(i.now);
                    if(displayed==i)description.setText(program(i));
                });
            };
            if(index<5)ui.postDelayed(update,index*210L+100);
            card.setTag((Runnable)()->{if(!i.now.isEmpty())subtitle.setText(i.now);update.run();feature(i);});
        }
        void quickGroups(){
            if(source.groups.isEmpty())return;
            LinkedHashMap<String,String> picks=new LinkedHashMap<>();
            if(feature!=null&&starred(feature)&&source.groups.containsKey(feature.categoryId))
                picks.put(feature.categoryId,feature.group);
            for(String word:new String[]{"HINDI","GUJARATI","ENGLISH NEWS","CRICKET","PUNJABI","TAMIL","SPORTS","TELUGU","MALAYALAM","MARATHI"}){
                String found=null;
                for(Map.Entry<String,String> e:source.groups.entrySet()){
                    String val=e.getValue().toUpperCase(Locale.ROOT);
                    if(!featuredGroup(val))continue;
                    if(val.contains(word)&&found==null)found=e.getKey();
                    if(val.equals(word)){found=e.getKey();break;}
                }
                if(found!=null)picks.put(found,source.groups.get(found));
            }
            for(Map.Entry<String,String> e:source.groups.entrySet()){
                if(picks.size()>=14)break;
                if(featuredGroup(e.getValue()))picks.put(e.getKey(),e.getValue());
            }
            Rail groups=new Rail("Channel groups",43);
            groups.end("All groups",()->allLive(false));
            for(Map.Entry<String,String> e:picks.entrySet()){
                String key=e.getKey(),name=e.getValue();
                int n=groups.tiles.size();
                int w=Math.max(129,Math.min(245,53+name.length()*9));
                FrameLayout tile=groups.tile(w,0xff29292f,()->openGroup(LIVE,key));
                TextView group=write(tile,name,14,0,w-38,43,13,TEXT,true);
                group.setLetterSpacing(.015f);
                write(tile,"›",w-22,0,17,43,21,MINT,false);
            }
        }

        void loadPosters(){
            long now=android.os.SystemClock.elapsedRealtime();
            if(shelfOwner==source&&now-shelfTime<180000&&moviesHome!=null){
                posterRails(moviesHome,seriesHome,seriesCategory);return;
            }
            pool.execute(()->{
                Map<String,String> categories=Collections.emptyMap();
                try{categories=source.categories(MOVIE);}catch(Exception ignored){}
                String seriesId=null;
                for(Map.Entry<String,String> e:categories.entrySet()){
                    String name=e.getValue().toUpperCase(Locale.ROOT);
                    if(name.contains("WEB SERIES")||name.contains("TV SHOWS")||name.contains("SERIES")){
                        seriesId=e.getKey();
                        if(name.contains("WEB SERIES"))break;
                    }
                }
                if(source.closed)return;
                List<Item> movies=new ArrayList<>(),series=new ArrayList<>();
                try{movies.addAll(source.listing(MOVIE,"*","",1).items);}catch(Exception ignored){}
                if(source.closed)return;
                if(seriesId!=null){
                    try{series.addAll(source.listing(MOVIE,seriesId,"",1).items);}catch(Exception ignored){}
                }else{
                    try{series.addAll(source.listing(SERIES,"*","",1).items);}catch(Exception ignored){}
                }
                final String chosen=seriesId;
                later(mark,()->{
                    if(portal!=source||source.closed)return;
                    if(!movies.isEmpty()){
                        shelfOwner=source;shelfTime=android.os.SystemClock.elapsedRealtime();
                        moviesHome=movies;seriesHome=series;seriesCategory=chosen;
                    }
                    posterRails(movies,series,chosen);restore();
                });
            });
        }
        void posterRails(List<Item> movies,List<Item> series,String category){
            if(!movies.isEmpty())posters("Movies",movies,()->section(MOVIE));
            if(!series.isEmpty())posters(category==null?"Series":"Series   /   "+series.get(0).group,series,
                ()->{if(category==null)section(SERIES);else openGroup(MOVIE,category);});
        }
        void posters(String heading,List<Item> data,Runnable more){
            Rail rail=new Rail(heading,197);
            for(Item i:data){
                if(rail.tiles.size()>=12)break;
                if(!featuredGroup(i.group))continue;
                final int index=rail.tiles.size();
                FrameLayout tile=rail.tile(119,TINT[index%TINT.length],()->details(i,returnHere(heading,i)));
                bookmark(heading,i,tile);
                tile.setContentDescription(i.name);
                TextView placeholder=write(tile,i.name,9,18,101,117,15,TEXT,true);
                placeholder.setSingleLine(false);placeholder.setMaxLines(5);placeholder.setGravity(Gravity.CENTER);
                if(!i.art.isEmpty()){
                    ImageView image=new ImageView(Showcase.this);
                    image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    put(tile,image,0,0,119,161);
                    Glide.with(Showcase.this).load(i.art).centerCrop().into(image);
                }
                write(tile,i.name,8,161,103,36,13,TEXT,true);
            }
            rail.end("View all",more);
        }

        void animateTile(View v,boolean focused){
            float scale=focused?1.035f:1;
            v.animate().scaleX(scale).scaleY(scale).setDuration(130).start();
        }
        void target(View v,int row,int col,Runnable run){
            v.setFocusable(true);v.setClickable(true);
            v.setOnClickListener(view->run.run());
            v.setOnKeyListener((view,key,event)->{
                if(key<19||key>22)return false;
                if(key==19&&row==0&&tab!=null){
                    if(event.getAction()==KeyEvent.ACTION_DOWN)tab.requestFocus();
                    return true;
                }
                if(event.getAction()!=KeyEvent.ACTION_DOWN)return true;
                int next=row,pos=col;
                if(key==19)next--;
                if(key==20)next++;
                if(key==21)pos--;
                if(key==22)pos++;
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
            final int row=rows.size();
            final int h;
            final LinearLayout strip=new LinearLayout(Showcase.this);
            final HorizontalScrollView carousel=new HorizontalScrollView(Showcase.this);
            Rail(String heading,int height){
                h=height;rows.add(tiles);
                TextView name=label(heading,19,TEXT,true);name.setLetterSpacing(-.012f);
                name.setPadding(dx(inset),0,dx(inset),0);
                column.addView(name,MATCH,d(30));
                carousel.setHorizontalScrollBarEnabled(false);carousel.setFocusable(false);
                carousel.setOverScrollMode(View.OVER_SCROLL_NEVER);
                carousel.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
                strip.setPadding(dx(inset),d(6),dx(inset),d(12));strip.setClipChildren(false);
                strip.setClipToPadding(false);
                carousel.addView(strip,WRAP,MATCH);
                column.addView(carousel,MATCH,d(h+18));
            }
            void clearCards(){releaseArt(strip);strip.removeAllViews();tiles.clear();}
            FrameLayout tile(int w,int tint,Runnable action){
                int index=tiles.size();
                FrameLayout tile=new FrameLayout(Showcase.this);
                tile.setBackground(cover(tint));tile.setClipToOutline(true);
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dx(w),d(h));
                lp.rightMargin=dx(gutter);
                strip.addView(tile,lp);tiles.add(tile);target(tile,row,index,action);
                tile.setOnFocusChangeListener((v,f)->{
                    tile.setForeground(f?shape(0,7,Color.WHITE):null);animateTile(tile,f);
                    if(!f)return;
                    cardsVisited=true;
                    ui.postDelayed(()->{
                        if(page!=mark||!tile.isFocused())return;
                        Object hook=tile.getTag();if(hook instanceof Runnable)((Runnable)hook).run();
                    },250);
                    tile.post(()->{
                        if(page!=mark||!tile.isFocused())return;
                        int left=tile.getLeft()-dx(inset),right=tile.getRight()+dx(inset);
                        if(left<carousel.getScrollX())carousel.smoothScrollTo(Math.max(0,left),0);
                        else if(right>carousel.getScrollX()+carousel.getWidth())carousel.smoothScrollTo(right-carousel.getWidth(),0);
                        int top=carousel.getTop()-d(98),bottom=carousel.getBottom()+d(15);
                        if(row==1){scroll.smoothScrollTo(0,0);return;}
                        if(top<scroll.getScrollY())scroll.smoothScrollTo(0,Math.max(0,top));
                        else if(bottom>scroll.getScrollY()+scroll.getHeight())scroll.smoothScrollTo(0,bottom-scroll.getHeight());
                    });
                });
                return tile;
            }
            void end(String caption,Runnable more){
                FrameLayout tile=tile(129,0xff272a32,more);
                write(tile,caption+"   ›",0,0,129,h,15,MINT,true).setGravity(Gravity.CENTER);
            }
        }
    }
}
