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
        super.clear(b);showcasePage=null;
    }

    void showcase(){
        screen(this::finish,false);redraw=this::home;
        layer.removeAllViews();
        HomePage h=new HomePage();
        showcasePage=h;
        h.render();
        navigation("home");
        h.watch.requestFocus();
    }

    // Called once after the background index completes. Do not steal focus from
    // a person browsing, or rebuild the screen for every page of channels.
    void refreshShowcase(){
        HomePage h=showcasePage;
        if(h!=null&&h.mark==page&&h.source==portal)h.refresh();
    }

    private final class HomePage {
        final int mark=page;
        final Portal source=portal;
        final ScrollView scroll=new ScrollView(Showcase.this);
        final LinearLayout column=new LinearLayout(Showcase.this);
        final FrameLayout stage=new FrameLayout(Showcase.this);
        final ArrayList<ArrayList<View>> rows=new ArrayList<>();
        final ArrayList<View> actions=new ArrayList<>();
        final Set<String> requested=new HashSet<>();
        final int height=222+Math.min(72,Math.max(0,vh()-540)/5);
        final int inset=32;
        final int gutter=12;
        TextView watch,title,eyebrow,description;
        Item feature;
        Rail live;
        boolean cardsVisited;

        void render(){
            scroll.setVerticalScrollBarEnabled(false);
            scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
            scroll.setFillViewport(true);scroll.setFocusable(false);
            scroll.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
            column.setOrientation(LinearLayout.VERTICAL);
            column.setPadding(0,0,0,d(34));column.setClipChildren(false);
            scroll.addView(column,MATCH,WRAP);
            box(layer,scroll,0,63,MATCH,vh()-63);
            column.addView(stage,MATCH,d(height));
            rows.add(actions);
            hero();
            live=new Rail("On now",96);
            refresh();
            quickGroups();
            // Leave bandwidth and a worker free for initial channel indexing.
            ui.postDelayed(()->{if(mark==page)loadPosters();},180);
        }

        void put(FrameLayout host,View child,int x,int y,int w,int h){
            FrameLayout.LayoutParams l=new FrameLayout.LayoutParams(w<0?w:dx(w),h<0?h:d(h));
            l.leftMargin=dx(x);l.topMargin=d(y);host.addView(child,l);
        }
        TextView write(FrameLayout host,String value,int x,int y,int w,int h,int size,int color,boolean bold){
            TextView t=label(value,size,color,bold);
            put(host,t,x,y,w,h);return t;
        }
        void shade(GradientDrawable.Orientation dir,int... stops){
            View v=new View(Showcase.this);v.setBackground(new GradientDrawable(dir,stops));
            stage.addView(v,MATCH,MATCH);
        }
        GradientDrawable cover(int tint){
            GradientDrawable g=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{tint,0xff11212f,0xff0d1926});
            g.setCornerRadius(d(11));g.setStroke(Math.max(1,d(1)),0x18ffffff);return g;
        }
        void hero(){
            ImageView scenic=new ImageView(Showcase.this);
            scenic.setImageResource(R.drawable.cinema);
            // Anchor the panoramic image at top right, letting the content
            // side dissolve into the background instead of cutting off the peak.
            scenic.setScaleType(ImageView.ScaleType.MATRIX);
            int iw=scenic.getDrawable().getIntrinsicWidth(),ih=scenic.getDrawable().getIntrinsicHeight();
            float ratio=Math.max(dx(681)/(float)iw,d(height)/(float)ih);
            Matrix transform=new Matrix();transform.setScale(ratio,ratio);
            transform.postTranslate(dx(960)-ratio*iw,0);
            scenic.setImageMatrix(transform);
            stage.addView(scenic,MATCH,MATCH);
            shade(GradientDrawable.Orientation.LEFT_RIGHT,INK,0xff070e18,0x84070e18,0x12070e18,0x00070e18);
            shade(GradientDrawable.Orientation.TOP_BOTTOM,0x39070e18,0x00070e18,0x00070e18,0x00070e18,0x15070e18,INK);
            int y=(height-190)/2;
            View dot=new View(Showcase.this);dot.setBackground(shape(MINT,5,0));
            put(stage,dot,inset+1,y+8,8,8);
            eyebrow=write(stage,"",inset+17,y,521,24,12,MINT,true);
            eyebrow.setLetterSpacing(.11f);
            title=write(stage,"",inset-2,y+25,565,69,46,TEXT,true);
            title.setLetterSpacing(-.035f);
            description=write(stage,"",inset,y+94,499,28,17,0xffd9e4ef,false);
            watch=action("▶    Watch live",inset,y+140,150,()->{if(feature!=null)play(feature,"");else section(LIVE);});
            action("▦    Sports Mix",inset+161,y+140,143,()->section("mix"));
            action("Guide",inset+315,y+140,91,()->section("guide"));
        }
        TextView action(String name,int x,int y,int w,Runnable run){
            TextView t=write(stage,name,x,y,w,44,16,TEXT,true);
            t.setGravity(Gravity.CENTER);
            t.setBackground(shape(0xda1c2c3e,10,0x33ffffff));
            final int col=actions.size();
            actions.add(t);target(t,0,col,run);
            t.setOnFocusChangeListener((v,focused)->{
                t.setBackground(shape(focused?MINT:0xda1c2c3e,10,focused?0:0x33ffffff));
                t.setTextColor(focused?INK:TEXT);
                animateTile(t,focused);
                if(focused)scroll.smoothScrollTo(0,0);
            });
            return t;
        }
        void refresh(){
            if(channels.isEmpty()||cardsVisited)return;
            Item recent=last();
            LinkedHashMap<String,Item> picks=new LinkedHashMap<>();
            if(recent!=null)picks.put(recent.key(),recent);
            for(Item i:channels){
                if(picks.size()>=12)break;
                if(starred(i))picks.put(i.key(),i);
            }
            for(Item i:channels){
                if(picks.size()>=12)break;
                picks.put(i.key(),i);
            }
            feature=picks.values().iterator().next();
            Item selected=feature;
            requested.clear();
            eyebrow.setText("LIVE TV   /   "+selected.group.toUpperCase(Locale.ROOT));
            title.setText(selected.name);
            title.setTextSize(0,d(selected.name.length()>27?30:selected.name.length()>19?37:46));
            description.setText(program(selected));
            live.clearCards();
            for(Item i:picks.values())liveChannel(i);
            live.end("All channels",()->section(LIVE));
        }
        String program(Item i){
            String channel=i.num.isEmpty()?"":"Channel "+i.num;
            return i.now.isEmpty()?channel:channel.isEmpty()?i.now:channel+"   •   "+i.now;
        }
        void liveChannel(Item i){
            int index=live.tiles.size();
            FrameLayout card=live.tile(170,TINT[index%TINT.length],()->play(i,""));
            if(!i.art.isEmpty()){
                ImageView icon=new ImageView(Showcase.this);
                icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
                put(card,icon,12,10,48,28);
                Glide.with(Showcase.this).load(i.art).fitCenter().into(icon);
            }else{
                TextView pill=write(card,"LIVE",12,12,43,18,10,MINT,true);
                pill.setGravity(Gravity.CENTER);pill.setLetterSpacing(.08f);
                pill.setBackground(shape(0x2569f8d1,5,0));
            }
            TextView id=write(card,(starred(i)?"★  ":"")+i.num,59,10,99,25,13,SUB,true);
            id.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
            write(card,i.name,12,40,146,25,16,TEXT,true);
            TextView subtitle=write(card,i.now.isEmpty()?i.group:i.now,12,65,146,22,13,SUB,false);
            Runnable update=()->{
                if(page!=mark||card.getParent()==null||!i.now.isEmpty()||!requested.add(i.key()))return;
                epg(i,()->{
                    if(!i.now.isEmpty())subtitle.setText(i.now);
                    if(feature==i)description.setText(program(i));
                });
            };
            if(index<4)ui.postDelayed(update,index*210L+90);
            card.setTag(update);
        }

        void quickGroups(){
            if(source.groups.isEmpty())return;
            LinkedHashMap<String,String> picks=new LinkedHashMap<>();
            for(String word:new String[]{"HINDI","GUJARATI","ENGLISH NEWS","CRICKET","PUNJABI","TAMIL","SPORTS","TELUGU","MALAYALAM","MARATHI"}){
                String found=null;
                for(Map.Entry<String,String> e:source.groups.entrySet()){
                    String val=e.getValue().toUpperCase(Locale.ROOT);
                    if(val.contains(word)&&found==null)found=e.getKey();
                    if(val.equals(word)){found=e.getKey();break;}
                }
                if(found!=null)picks.put(found,source.groups.get(found));
            }
            for(Map.Entry<String,String> e:source.groups.entrySet()){
                if(picks.size()>=14)break;
                picks.put(e.getKey(),e.getValue());
            }
            Rail groups=new Rail("Channel groups",57);
            for(Map.Entry<String,String> e:picks.entrySet()){
                String key=e.getKey(),name=e.getValue();
                int n=groups.tiles.size();
                int w=Math.max(129,Math.min(245,53+name.length()*9));
                FrameLayout tile=groups.tile(w,TINT[(n+2)%TINT.length],()->openGroup(LIVE,key));
                TextView group=write(tile,name,14,0,w-38,57,14,TEXT,true);
                group.setLetterSpacing(.015f);
                write(tile,"›",w-22,0,17,55,21,MINT,false);
            }
            groups.end("All groups",()->section(LIVE));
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
                    posterRails(movies,series,chosen);
                });
            });
        }
        void posterRails(List<Item> movies,List<Item> series,String category){
            if(!movies.isEmpty())posters("On demand",movies,()->section(MOVIE));
            if(!series.isEmpty())posters(category==null?"Series":"Series   /   "+series.get(0).group,series,
                ()->{if(category==null)section(SERIES);else openGroup(MOVIE,category);});
        }
        void posters(String heading,List<Item> data,Runnable more){
            Rail rail=new Rail(heading,197);
            for(Item i:data){
                if(rail.tiles.size()>=12)break;
                final int index=rail.tiles.size();
                FrameLayout tile=rail.tile(119,TINT[index%TINT.length],()->details(i,()->{
                    home();
                    HomePage restored=showcasePage;
                    if(restored==null||restored.source!=source)return;
                    restored.scroll.post(()->{
                        if(page!=restored.mark||rail.row>=restored.rows.size())return;
                        List<View> list=restored.rows.get(rail.row);
                        if(index<list.size())list.get(index).requestFocus();
                    });
                }));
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
                if(key==19&&row==0)return false;
                if(event.getAction()!=KeyEvent.ACTION_DOWN)return true;
                int next=row,pos=col;
                if(key==19)next--;
                if(key==20)next++;
                if(key==21)pos--;
                if(key==22)pos++;
                if(next<0||next>=rows.size()||pos<0)return true;
                ArrayList<View> r=rows.get(next);
                if(!r.isEmpty())r.get(Math.min(r.size()-1,pos)).requestFocus();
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
                TextView name=label(heading,20,TEXT,true);
                name.setPadding(dx(inset),0,dx(inset),0);
                column.addView(name,MATCH,d(33));
                carousel.setHorizontalScrollBarEnabled(false);carousel.setFocusable(false);
                carousel.setOverScrollMode(View.OVER_SCROLL_NEVER);
                carousel.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
                strip.setPadding(dx(inset),d(6),dx(inset),d(12));strip.setClipChildren(false);
                strip.setClipToPadding(false);
                carousel.addView(strip,WRAP,MATCH);
                column.addView(carousel,MATCH,d(h+18));
            }
            void clearCards(){strip.removeAllViews();tiles.clear();}
            FrameLayout tile(int w,int tint,Runnable action){
                int index=tiles.size();
                FrameLayout tile=new FrameLayout(Showcase.this);
                tile.setBackground(cover(tint));tile.setClipToOutline(true);
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dx(w),d(h));
                lp.rightMargin=dx(gutter);
                strip.addView(tile,lp);tiles.add(tile);target(tile,row,index,action);
                tile.setOnFocusChangeListener((v,f)->{
                    tile.setForeground(f?shape(0,11,MINT):null);animateTile(tile,f);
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
                        int top=carousel.getTop()-d(37),bottom=carousel.getBottom()+d(8);
                        if(top<scroll.getScrollY())scroll.smoothScrollTo(0,Math.max(0,top));
                        else if(bottom>scroll.getScrollY()+scroll.getHeight())scroll.smoothScrollTo(0,bottom-scroll.getHeight());
                    });
                });
                return tile;
            }
            void end(String caption,Runnable more){
                FrameLayout tile=tile(129,0xff203a4c,more);
                write(tile,caption+"   ›",0,0,129,h,15,MINT,true).setGravity(Gravity.CENTER);
            }
        }
    }
}
