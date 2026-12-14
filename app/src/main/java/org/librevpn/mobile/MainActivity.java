package org.librevpn.mobile;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import de.blinkt.openvpn.api.*;
import java.util.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;

public final class MainActivity extends Activity {
    private static final int BG=0xfff5f6fa, INK=0xff202738, MUTED=0xff657083, GOLD=0xffe9ab08, GREEN=0xff16845b, WHITE=0xffffffff;
    private static final String ENGINE="de.blinkt.openvpn";
    private static final int API_PERMISSION=10, VPN_PERMISSION=11, IMPORT=12;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private IOpenVPNAPIService api; private boolean bound, registered, ready, loading, permissionPending, starting, stopping, connected, otherActive;
    private static final long ATTEMPT_MS=20000, STOP_MS=10000;
    private final ArrayDeque<Catalog.Relay> retries=new ArrayDeque<>();
    private int attempt, totalAttempts; private boolean retryAfterStop, uncertain, switching; private String stopReason;
    private long since, requestedAt; private String activeUuid, pendingConfig, manualConfig; private boolean seenOwn;
    private TextView status,timer,hint,engineStatus; private Spinner countries,servers; private Button refresh,importBtn,engineBtn,backupBtn; private Power power;
    private List<Catalog.Relay> catalog=new ArrayList<>(), filtered=new ArrayList<>();
    private final Runnable clock=new Runnable(){public void run(){
        long now=SystemClock.elapsedRealtime();
        if(connected){long t=(now-since)/1000;timer.setText(String.format(Locale.ROOT,"%02d:%02d:%02d",t/3600,(t/60)%60,t%60));}
        if(starting&&!switching&&now-requestedAt>=ATTEMPT_MS) stopTunnel(!retries.isEmpty(),"Délai de connexion dépassé");
        else if(stopping&&now-requestedAt>=STOP_MS){retries.clear();retryAfterStop=false;stopping=false;uncertain=true;ready=false;status.setText("Arrêt à vérifier");hint.setText("Ouvrez OpenVPN et arrêtez le tunnel avant de réessayer.");updateControls();}
        ui.postDelayed(this,1000);
    }};
    @Override public void onCreate(Bundle b){super.onCreate(b);activeUuid=getPreferences(0).getString("uuid",null);build();ui.post(clock);loadInitialCatalog();}
    @Override protected void onResume(){super.onResume();if(!bound)bindEngine();}
    @Override protected void onDestroy(){ui.removeCallbacksAndMessages(null);worker.shutdownNow();if(api!=null&&registered)try{api.unregisterStatusCallback(callback);}catch(Exception ignored){}if(bound)unbindService(connection);super.onDestroy();}
    private int dp(float n){return (int)(n*getResources().getDisplayMetrics().density+.5f);}
    private TextView text(String s,int size,int color,boolean bold){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);if(bold)t.setTypeface(null,Typeface.BOLD);return t;}
    private GradientDrawable shape(int c,int radius){GradientDrawable d=new GradientDrawable();d.setColor(c);d.setCornerRadius(dp(radius));return d;}
    private void add(LinearLayout p,View v,int top,int height){LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,height<0?height:dp(height));lp.topMargin=dp(top);p.addView(v,lp);}
    private Button button(String s,int color,Runnable f){Button b=new Button(this);b.setText(s);b.setTextColor(INK);b.setAllCaps(false);b.setTextSize(15);b.setBackground(shape(color,12));b.setOnClickListener(v->f.run());return b;}
    private void center(TextView t){t.setGravity(Gravity.CENTER);}
    private void build(){
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setBackgroundColor(BG);
        LinearLayout col=new LinearLayout(this);col.setOrientation(LinearLayout.VERTICAL);col.setPadding(dp(23),dp(22),dp(23),dp(24));scroll.addView(col);setContentView(scroll);
        scroll.setOnApplyWindowInsetsListener((v,i)->{if(Build.VERSION.SDK_INT>=30){android.graphics.Insets in=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());v.setPadding(in.left,in.top,in.right,in.bottom);}return i;});
        TextView logo=text("LIBRE / VPN",30,INK,true);center(logo);add(col,logo,0,-2);TextView tagline=text("GRATUIT  ·  SANS COMPTE  ·  ANDROID",11,MUTED,true);center(tagline);add(col,tagline,4,-2);
        TextView badge=text("RELAIS PUBLICS     •     0 € / abonnement",13,GREEN,true);center(badge);badge.setBackground(shape(WHITE,14));add(col,badge,20,42);
        power=new Power();LinearLayout.LayoutParams pp=new LinearLayout.LayoutParams(dp(185),dp(185));pp.gravity=Gravity.CENTER;pp.topMargin=dp(16);col.addView(power,pp);power.setContentDescription("Connexion ou déconnexion VPN");power.setOnClickListener(v->toggle());
        status=text("État du tunnel inconnu",23,INK,true);center(status);add(col,status,8,-2);timer=text("00:00:00",15,MUTED,false);center(timer);add(col,timer,4,-2);
        LinearLayout card=new LinearLayout(this);card.setOrientation(1);card.setPadding(dp(15),dp(13),dp(15),dp(13));card.setBackground(shape(WHITE,16));add(col,card,18,-2);add(card,text("PAYS DU SERVEUR",11,MUTED,true),0,-2);countries=new Spinner(this);add(card,countries,4,46);add(card,text("RELAIS · DÉBIT ANNONCÉ",11,MUTED,true),5,-2);servers=new Spinner(this);add(card,servers,4,48);
        setSpinner(countries,Collections.singletonList("Automatique"));setSpinner(servers,Collections.singletonList("Catalogue non chargé"));countries.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){public void onItemSelected(AdapterView<?> p,View v,int i,long id){filter();}public void onNothingSelected(AdapterView<?> p){}});
        refresh=button("Actualiser les serveurs",GOLD,this::refresh);add(col,refresh,12,49);importBtn=button("Importer un fichier .ovpn",WHITE,this::importProfile);add(col,importBtn,8,46);
        engineBtn=button("Ouvrir / installer OpenVPN",WHITE,this::openEngine);add(col,engineBtn,8,46);
        backupBtn=button("Secours réseau : Proton / Psiphon",WHITE,this::backup);add(col,backupBtn,8,49);
        engineStatus=text("Moteur : vérification…",13,MUTED,false);add(col,engineStatus,12,-2);hint=text("Relais publics : disponibilité variable. Pas de garantie d’anonymat.",13,MUTED,false);add(col,hint,8,-2);
        TextView warning=text("Les relais sont exploités par des tiers. Ne pas utiliser pour la banque ou les données confidentielles. Aucun kill switch intégré.",12,MUTED,false);add(col,warning,12,-2);
        updateControls();
    }
    private void setSpinner(Spinner s,List<String> items){ArrayAdapter<String> a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,items);a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);s.setAdapter(a);}
    private void filter(){if(countries.getSelectedItem()==null)return;String c=countries.getSelectedItem().toString();manualConfig=null;filtered=new ArrayList<>();List<String> labels=new ArrayList<>();for(Catalog.Relay r:catalog)if(c.equals("Automatique")||r.country.equals(c)){filtered.add(r);labels.add(r.toString());}if(labels.isEmpty())labels.add("Aucun relais disponible");setSpinner(servers,labels);}
    private void showCatalog(List<Catalog.Relay> list,boolean cached){if(isDestroyed())return;loading=false;catalog=list;TreeSet<String> names=new TreeSet<>();for(Catalog.Relay r:list)names.add(r.country);List<String> options=new ArrayList<>();options.add("Automatique");options.addAll(names);setSpinner(countries,options);filter();hint.setText(cached?"Catalogue local (moins de 72 h) : "+list.size()+" relais, disponibilité non vérifiée.":list.size()+" relais compatibles trouvés.");updateControls();}
    private void loadInitialCatalog(){
        loading=true;updateControls();worker.execute(()->{try{List<Catalog.Relay> list=Catalog.readCache(new File(getFilesDir(),"catalog.csv"),System.currentTimeMillis());ui.post(()->showCatalog(list,true));}
        catch(Exception e){ui.post(()->{if(isDestroyed())return;loading=false;refresh();});}});
    }
    private void refresh(){if(loading||starting||stopping||connected)return;loading=true;hint.setText("Chargement du catalogue VPN Gate…");updateControls();worker.execute(()->{File cache=new File(getFilesDir(),"catalog.csv");try{List<Catalog.Relay> list=Catalog.fetch(cache);ui.post(()->showCatalog(list,false));}catch(Exception e){try{List<Catalog.Relay> list=Catalog.readCache(cache,System.currentTimeMillis());ui.post(()->showCatalog(list,true));}catch(Exception ignored){ui.post(()->{if(isDestroyed())return;loading=false;hint.setText("Catalogue inaccessible : importez un .ovpn ou utilisez Secours réseau.");updateControls();});}}});}
    private void backup(){if(connected||starting||stopping||otherActive||permissionPending){new AlertDialog.Builder(this).setMessage("Déconnectez d’abord le tunnel OpenVPN actif.").setPositiveButton("OK",null).show();return;}new AlertDialog.Builder(this).setTitle("Solutions externes gratuites").setMessage("Déconnectez tout VPN actif. Proton Free (compte requis, Stealth) et Psiphon (offre gratuite avec limites possibles) se pilotent dans leurs propres applications. LibreVPN ne confirme pas leur état. Si le site Psiphon est bloqué : courriel vide à get@psiphon3.com.").setPositiveButton("Proton VPN",(d,w)->openBackup(new String[]{"ch.protonvpn.android","ch.protonvpn.android.reproducible"},"https://protonvpn.com/download-android")).setNeutralButton("Psiphon",(d,w)->openBackup(new String[]{"com.psiphon3","com.psiphon3.subscription"},"https://www.psiphon.ca/en/download")).setNegativeButton("Fermer",null).show();}
    private void openBackup(String[] packages,String url){try{for(String pkg:packages){Intent app=getPackageManager().getLaunchIntentForPackage(pkg);if(app!=null){startActivity(app);return;}}startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url)));}catch(ActivityNotFoundException e){hint.setText("Aucune application ni navigateur disponible.");}}
    private void importProfile(){Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);i.setType("*/*");i.addCategory(Intent.CATEGORY_OPENABLE);startActivityForResult(i,IMPORT);}
    private void openEngine(){Intent app=getPackageManager().getLaunchIntentForPackage(ENGINE);if(app!=null){startActivity(app);return;}try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("market://details?id="+ENGINE)));}catch(ActivityNotFoundException e){startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://play.google.com/store/apps/details?id="+ENGINE)));}}
    private void bindEngine(){Intent i=new Intent("de.blinkt.openvpn.api.IOpenVPNAPIService").setPackage(ENGINE);try{bound=bindService(i,connection,BIND_AUTO_CREATE);}catch(Exception e){bound=false;}if(!bound){engineStatus.setText("Moteur manquant : installez OpenVPN for Android.");updateControls();}}
    private final ServiceConnection connection=new ServiceConnection(){public void onServiceConnected(ComponentName n,IBinder b){api=IOpenVPNAPIService.Stub.asInterface(b);engineStatus.setText("Moteur OpenVPN détecté");authorize(false);}public void onServiceDisconnected(ComponentName n){api=null;ready=false;registered=false;connected=false;starting=false;stopping=false;permissionPending=false;retries.clear();retryAfterStop=false;switching=false;uncertain=true;status.setText("État du tunnel inconnu");engineStatus.setText("Moteur déconnecté");updateControls();}};
    private void authorize(boolean launch){if(api==null)return;try{Intent i=api.prepare(getPackageName());if(i==null){if(!registered){api.registerStatusCallback(callback);registered=true;}engineStatus.setText("Moteur OpenVPN autorisé");}else if(launch){permissionPending=true;startActivityForResult(i,API_PERMISSION);}else{engineStatus.setText("Autorisation OpenVPN requise au premier lancement");status.setText("Prêt à demander l’autorisation");}}catch(Exception e){error("Autorisation OpenVPN",e);}}
    private final IOpenVPNStatusCallback callback=new IOpenVPNStatusCallback.Stub(){public void newStatus(String uuid,String state,String msg,String level){ui.post(()->applyStatus(uuid,state,level));}};
    private void applyStatus(String uuid,String state,String level){
        if(isDestroyed())return;
        boolean own=activeUuid!=null&&activeUuid.equals(uuid);
        boolean off="LEVEL_NOTCONNECTED".equals(level)||"NOPROCESS".equals(state);
        if(switching){
            if(!off&&!own){switching=false;starting=false;retries.clear();otherActive=true;status.setText("Autre tunnel OpenVPN actif");updateControls();}
            return;
        }
        if(stopping){
            // Do not launch a second tunnel before the engine confirms that the first is off.
            if(off){stopping=false;connected=false;starting=false;ready=true;uncertain=false;otherActive=false;timer.setText("00:00:00");
                boolean next=retryAfterStop&&!retries.isEmpty();retryAfterStop=false;
                if(next){switching=true;starting=true;seenOwn=false;requestedAt=SystemClock.elapsedRealtime();status.setText("Relais suivant…");updateControls();ui.postDelayed(()->{if(!isDestroyed()&&switching&&starting&&!stopping&&!retries.isEmpty()){switching=false;pendingConfig=retries.removeFirst().config;startTunnel();}},500);}
                else {retries.clear();status.setText("Déconnecté");hint.setText(stopReason==null?"Tunnel arrêté.":stopReason);updateControls();}
            }else if(!own){retries.clear();retryAfterStop=false;otherActive=true;}
            return;
        }
        if(uncertain&&!off){status.setText("État à vérifier dans OpenVPN");updateControls();return;}
        if(off){
            if(starting&&!seenOwn&&SystemClock.elapsedRealtime()-requestedAt<5000)return;
            ready=true;uncertain=false;otherActive=false;connected=false;timer.setText("00:00:00");
            if(starting&&!retries.isEmpty()){switching=true;seenOwn=false;requestedAt=SystemClock.elapsedRealtime();status.setText("Relais suivant…");updateControls();ui.postDelayed(()->{if(!isDestroyed()&&switching&&starting&&!stopping&&!retries.isEmpty()){switching=false;pendingConfig=retries.removeFirst().config;startTunnel();}},500);return;}
            if(starting)hint.setText("Aucun relais essayé n’a établi de tunnel. Consultez le journal OpenVPN.");
            starting=false;retries.clear();status.setText("Déconnecté");updateControls();return;
        }
        if(!own){if(starting&&!seenOwn)return;retries.clear();otherActive=true;connected=false;starting=false;ready=true;status.setText("Autre tunnel OpenVPN actif");hint.setText("Arrêtez cet autre tunnel dans OpenVPN avant de connecter LibreVPN.");updateControls();return;}
        ready=true;otherActive=false;seenOwn=true;
        if("LEVEL_CONNECTED".equals(level)){if(!connected)since=SystemClock.elapsedRealtime();connected=true;starting=false;retries.clear();status.setText("Connecté");hint.setText("Tunnel confirmé par OpenVPN. Vérifiez votre IP et les fuites DNS séparément.");}
        else if("LEVEL_AUTH_FAILED".equals(level)){connected=false;stopTunnel(!retries.isEmpty(),"Authentification refusée");return;}
        else{connected=false;if(!starting){starting=true;requestedAt=SystemClock.elapsedRealtime();}status.setText("Connexion / reconnexion…");hint.setText((totalAttempts>0?"Essai "+attempt+"/"+totalAttempts+" · ":"")+"État OpenVPN : "+state);}
        updateControls();
    }
    private void stopTunnel(boolean retry,String reason){
        switching=false;retryAfterStop=retry;stopReason=reason;if(!retry)retries.clear();
        if(api==null||activeUuid==null){starting=false;stopping=false;uncertain=true;ready=false;status.setText("Arrêt à vérifier");updateControls();return;}
        try{stopping=true;starting=false;connected=false;requestedAt=SystemClock.elapsedRealtime();status.setText("Arrêt du tunnel…");hint.setText(reason);updateControls();api.disconnect();}
        catch(Exception e){stopping=false;retryAfterStop=false;retries.clear();uncertain=true;ready=false;status.setText("Arrêt à vérifier");hint.setText(reason+". Ouvrez OpenVPN.");updateControls();}
    }
    private void updateControls(){if(power==null)return;boolean busy=starting||stopping||permissionPending;boolean lock=busy||connected||otherActive||uncertain;countries.setEnabled(!lock&&!loading);servers.setEnabled(!lock&&!loading);refresh.setEnabled(!lock&&!loading);importBtn.setEnabled(!lock&&!loading);backupBtn.setEnabled(!lock);power.setEnabled(!loading&&!permissionPending&&!stopping);power.invalidate();status.setTextColor(connected?GREEN:INK);}
    private void toggle(){if(api==null||uncertain||otherActive){openEngine();return;}
        if(connected||starting){if(!ready||activeUuid==null){openEngine();return;}stopTunnel(false,"Arrêt demandé");return;}
        if(registered&&!ready){openEngine();return;}
        String cfg=manualConfig;final boolean automatic=cfg==null&&"Automatique".equals(String.valueOf(countries.getSelectedItem()));
        final int selected=servers.getSelectedItemPosition();
        if(cfg==null&&selected>=0&&selected<filtered.size())cfg=filtered.get(selected).config;
        if(cfg==null){hint.setText("Actualisez les serveurs ou importez un profil.");return;}final String chosen=cfg;
        new AlertDialog.Builder(this).setTitle("Relais public").setMessage("Le relais est exploité par un tiers. Le trafic peut sortir du VPN en cas de coupure. LibreVPN ne garantit pas l’anonymat. Continuer ?").setNegativeButton("Annuler",null).setPositiveButton("Continuer",(d,w)->{retries.clear();attempt=0;if(automatic){for(Catalog.Relay relay:Catalog.alternatives(filtered,selected,5))retries.add(relay);}totalAttempts=1+retries.size();pendingConfig=chosen;try{Intent i=api.prepare(getPackageName());if(i!=null){permissionPending=true;updateControls();startActivityForResult(i,API_PERMISSION);}else if(!registered){api.registerStatusCallback(callback);registered=true;permissionPending=true;updateControls();ui.postDelayed(this::afterApi,600);}else afterApi();}catch(Exception e){error("Autorisation",e);}}).show();}
    private void afterApi(){permissionPending=false;if(pendingConfig==null){updateControls();return;}if(otherActive||connected||!ready){pendingConfig=null;hint.setText("État du moteur à vérifier dans OpenVPN avant la connexion.");updateControls();return;}try{Intent i=api.prepareVPNService();if(i!=null){permissionPending=true;updateControls();startActivityForResult(i,VPN_PERMISSION);}else startTunnel();}catch(Exception e){error("Autorisation VPN",e);}}
    private void startTunnel(){permissionPending=false;if(pendingConfig==null||otherActive||connected||!ready||uncertain){pendingConfig=null;starting=false;retries.clear();updateControls();return;}try{attempt++;String old=activeUuid;APIVpnProfile p=api.addNewVPNProfile("LibreVPN",false,pendingConfig);pendingConfig=null;if(p==null||p.mUUID==null)throw new IOException("Profil refusé par OpenVPN");activeUuid=p.mUUID;getPreferences(0).edit().putString("uuid",activeUuid).apply();if(old!=null&&!old.equals(activeUuid))try{api.removeProfile(old);}catch(Exception ignored){}starting=true;seenOwn=false;requestedAt=SystemClock.elapsedRealtime();status.setText("Connexion…");hint.setText("Essai "+attempt+"/"+totalAttempts+" · délai de 20 s par relais");api.startProfile(activeUuid);updateControls();}catch(Exception e){error("Connexion",e);uncertain=true;ready=false;status.setText("État à vérifier dans OpenVPN");updateControls();}}
    private void error(String title,Exception e){retries.clear();retryAfterStop=false;switching=false;starting=false;stopping=false;permissionPending=false;pendingConfig=null;hint.setText(title+" : "+(e.getMessage()==null?e.getClass().getSimpleName():e.getMessage()));updateControls();}
    @Override protected void onActivityResult(int req,int result,Intent data){super.onActivityResult(req,result,data);if(req==API_PERMISSION||req==VPN_PERMISSION){permissionPending=false;if(result!=RESULT_OK){pendingConfig=null;hint.setText("Autorisation refusée.");updateControls();return;}try{if(req==API_PERMISSION){if(!registered){api.registerStatusCallback(callback);registered=true;}engineStatus.setText("Moteur OpenVPN autorisé");permissionPending=true;updateControls();ui.postDelayed(this::afterApi,600);}else startTunnel();}catch(Exception e){error("Autorisation",e);}return;}if(req==IMPORT&&result==RESULT_OK&&data!=null){Uri uri=data.getData();loading=true;updateControls();worker.execute(()->{try(InputStream in=getContentResolver().openInputStream(uri)){if(in==null)throw new IOException("Fichier illisible");String cfg=Catalog.profile(new String(Catalog.readBounded(in,200000),StandardCharsets.UTF_8),null);ui.post(()->{if(isDestroyed())return;loading=false;manualConfig=cfg;setSpinner(servers,Collections.singletonList("Profil importé"));hint.setText("Profil importé. Appuyez sur le bouton central.");updateControls();});}catch(Exception e){ui.post(()->{if(isDestroyed())return;loading=false;error("Profil refusé",e);});}});}}
    private final class Power extends View {private final Paint p=new Paint(3);Power(){super(MainActivity.this);setFocusable(true);}protected void onDraw(Canvas c){super.onDraw(c);float x=getWidth()/2f,y=getHeight()/2f,r=Math.min(x,y)-dp(12);int color=connected?GREEN:GOLD;if(!isEnabled())color=MUTED;p.setStyle(Paint.Style.FILL);p.setColor(connected?0xffdcefe6:0xffffedb9);c.drawCircle(x,y,r+dp(8),p);p.setColor(WHITE);c.drawCircle(x,y,r-dp(3),p);p.setColor(color);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(dp(5));c.drawCircle(x,y,r-dp(3),p);p.setStrokeWidth(dp(7));p.setStrokeCap(Paint.Cap.ROUND);float s=r*.48f;c.drawArc(x-s,y-s,x+s,y+s, -48,276,false,p);c.drawLine(x,y-s-dp(6),x,y-dp(4),p);}}
}
