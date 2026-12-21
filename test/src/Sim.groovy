import groovy.json.*
import org.codehaus.groovy.control.CompilerConfiguration
class Resp { int status; String data; boolean err; boolean hasError(){err} }
class TV { boolean on=true, deep=false, paired=true, allow=true, volDirect=false, muteUpnp=true; int vol=19; boolean mute=false
  int dropKeys=0; int dropWs=0, dropHttp=0; List keys=[]; String app=null; Set known=['3201907018807','3201910019365','3201901017640','111299001912','3202010022079'] as Set
  long powerLag=1800; int wol=0 }
abstract class Base extends Script {
  static Sim sim
  def getState(){sim.state}; def getDevice(){sim.device}; def getInterfaces(){[webSocket:sim.ws]}
  def propertyMissing(String n){ sim.settings[n] }
  long now(){sim.t}; void pauseExecution(n){sim.t+=n as long}
  def metadata(Closure c){ c.delegate=new Meta(sim:sim); c.resolveStrategy=Closure.DELEGATE_FIRST; c() }
  def getMACFromIP(ip){ sim.arp }; def runIn(s,h,o=[:]){sim.sched(s*1000L,h,o?.data)}; def runInMillis(s,h,o=[:]){sim.sched(s as long,h,o?.data)}
  def unschedule(h=null){ if(h) sim.q.removeAll{it.h==h&&it.kind=='s'} else sim.q.removeAll{it.kind=='s'} }
  def runEvery1Minute(h){sim.poll=h}; def schedule(c,h){sim.poll=h}
  def sendEvent(Map e){ sim.pending<<e }
  def updateDataValue(k,v){sim.dv[k]=v}; def getDataValue(k){sim.dv[k]}
  def sendHubCommand(a){ sim.wol() }
  def getLog(){ sim.logger }
  def asynchttpGet(cb,p,d=null){sim.http('GET',cb,p,d)}; def asynchttpPost(cb,p,d=null){sim.http('POST',cb,p,d)}; def asynchttpDelete(cb,p,d=null){sim.http('DELETE',cb,p,d)}
}
class Meta { Sim sim; def methodMissing(String n,a){ if(n=='command')sim.cmds<<a[0]; if(n=='capability')sim.caps<<a[0]; if(n=='attribute')sim.attrsDecl<<a[0]
   a.findAll{it instanceof Closure}.each{it.delegate=this;it.resolveStrategy=Closure.DELEGATE_FIRST;it()} }
   def propertyMissing(String n){ sim.settings[n] } }
class Sim {
  long t=1000000; Map state=[:], settings=[deviceIp:'10.0.0.1',logEnable:false], dv=[tokenSupport:'true',alternateWolMac:'AABBCCDDEEFF']
  Map attrs=[:]; List pending=[],q=[],logs=[],cmds=[],caps=[],attrsDecl=[]; TV tv=new TV(); String poll, arp='74:6d:fa:42:3a:be'; def drv; int gen=0
  def device=[currentValue:{n->attrs[n]}, displayName:'Test TV', deviceNetworkId:'x', setDeviceNetworkId:{}, updateSetting:{k,v->settings[k]=v.value}] as Expando
  def logger=[info:{logs<<"I $it".toString()},warn:{logs<<"W $it".toString()},debug:{logs<<"D $it".toString()}] as Expando
  def ws=[connect:{Map o,String u-> def g=++gen; if(tv.deep){ add(300,'webSocketStatus','failure: refused'); return }
      add(100,'webSocketStatus','status: open'); if(tv.dropWs-->0) return
      if(u.contains('token=12345678')||!tv.paired){ if(!tv.allow){add(500,'parse','{"event":"ms.channel.unauthorized"}');return}
         tv.paired=true; add(9000,'parse','{"event":"ms.channel.connect","data":{"token":"777"}}',g); return}
      add(250,'parse','{"event":"ms.channel.connect","data":{"clients":[]}}',g)},
    close:{ gen++; add(20,'webSocketStatus','status: closing') }, sendMessage:{m->recv(m)}] as Expando
  void add(d,h,a,g=null){ q<<[at:t+d,h:h,arg:a,has:true,kind:'w',g:g] }
  void sched(d,h,a){ q.removeAll{it.h==h&&it.kind=='s'}; q<<[at:t+d,h:h,arg:a,has:a!=null,kind:'s'] }
  void wol(){ tv.wol++; if(!tv.on){ q<<[at:t+2500,sys:{tv.deep=false}] } }
  void recv(String m){ def j=new JsonSlurper().parseText(m); if(j.method=='ms.channel.emit'){tv.keys<<'EMIT';return}
    def k=j.params.DataOfCmd-'KEY_'; if(tv.dropKeys-->0)return; if(j.params.Cmd!='Release')tv.keys<<k
    if(k=='VOLUP')tv.vol++; if(k=='VOLDOWN')tv.vol--; if(k=='MUTE')tv.mute=!tv.mute; if(k=='GUIDE'||k.isInteger())tv.app=null
    if(k=='POWER'){ def to=!tv.on; q<<[at:t+tv.powerLag,sys:{tv.on=to; if(!to)tv.app=null}] } }
  void http(m,cb,p,d){ def r=answer(m,p); d=d==null?null:new JsonSlurper().parseText(JsonOutput.toJson(d)); q<<[at:t+(r.status==408?p.timeout*1000:60),h:cb,arg:r,arg2:d,two:true,kind:'h'] }
  Resp answer(m,p){ String u=p.uri; if(tv.deep||tv.dropHttp-->0) return new Resp(status:408,err:true)
    if(u.contains('RenderingControl')){ if(!tv.on)return new Resp(status:500,err:true); String b=p.body
      if(b.contains('GetVolume'))return ok("<x><CurrentVolume>${tv.vol}</CurrentVolume></x>"); if(b.contains('GetMute'))return ok("<x><CurrentMute>${tv.mute?1:0}</CurrentMute></x>")
      if(b.contains('SetVolume')){ if(tv.volDirect)tv.vol=(b=~/DesiredVolume>(\d+)/)[0][1] as int; return ok('<x/>')}
      if(b.contains('SetMute')){ if(tv.muteUpnp)tv.mute=b.contains('Mute>1<'); return ok('<x/>')} }
    if(u.endsWith('/api/v2/')) return ok(JsonOutput.toJson([device:[PowerState:tv.on?'on':'standby',wifiMac:'aa:bb:cc:dd:ee:ff',model:'24_X',modelName:'QA85',TokenAuthSupport:'true',FrameTVSupport:'false',duid:'uuid:1']]))
    def id=u.substring(u.lastIndexOf('/')+1); if(id=='9Ur5IzDKqV.TizenYouTube'&&m=='POST')return ok('true'); if(!(id in tv.known))return new Resp(status:404,err:true)
    if(m=='POST'){ q<<[at:t+1500,sys:{tv.app=id}]; return ok('true') }; if(m=='DELETE'){tv.app=null;return ok('true')}
    return ok(JsonOutput.toJson([id:id,name:id,running:true,visible:tv.app==id])) }
  Resp ok(String s){ new Resp(status:200,data:s) }
  void end(){ pending.each{attrs[it.name]=it.value}; pending=[]; state=new JsonSlurper().parseText(JsonOutput.toJson(state)) as LinkedHashMap }
  void call(h,Object... a){ drv."$h"(*a); end() }
  void run(long ms, Closure until=null){ long stop=t+ms; while(true){ if(until&&until())return; def e=q.findAll{it.at<=stop}.min{it.at}; if(!e){t=Math.max(t,stop);return}
      q.remove(e); t=Math.max(t,e.at); if(e.sys){e.sys();continue}; if(e.g!=null&&e.g!=gen)continue
      if(e.two)call(e.h,e.arg,e.arg2) else if(e.has)call(e.h,e.arg) else call(e.h) } }
  double until(int ms, Closure c){ long s=t; run(ms,c); c()?(t-s)/1000.0:-1 }
  static int bad=0
  static void chk(String n, ok, extra=''){ if(!ok)bad++; println "${ok?'PASS':'FAIL'}  $n  $extra" }
  static Sim fresh(Closure tune=null){ def s=new Sim(); s.state=[token:'777']; Base.sim=s; def c=new CompilerConfiguration(scriptBaseClass:'Base')
    s.drv=new GroovyShell(Sim.classLoader,new Binding(),c).parse(new File(System.getProperty('driver'))); s.drv.run(); if(tune)tune(s); s.call('updated'); s.run(8000); s.tv.keys=[]; s.logs=[]; s }
  static void main(String[] x){
    def s=fresh(); println "commands: "+s.cmds.size()
    chk 'starts up, reads real state', s.attrs.switch=='on'&&s.attrs.volume==19&&s.attrs.healthStatus=='online'&&s.attrs.mute=='unmuted', s.attrs
    chk 'every attribute sent is declared or standard', (s.attrs.keySet()-(s.attrsDecl as Set)-(['switch','volume','level','mute','channel','mediaInputSource','supportedInputs','numberOfButtons'] as Set)).isEmpty()
    def J={String n,Sim z,String c,List a,String at,want-> z.call(c,*a); double d=z.until(10000){z.attrs[at]?.toString()==want.toString()}; chk("Jarvis: $n",d>=0,"confirmed in ${d}s keys=${z.tv.keys} ${z.logs.findAll{it[0]=='W'}}"); z.run(6000) }
    J('mute',s,'mute',[],'mute','muted'); J('unmute',s,'unmute',[],'mute','unmuted')
    J('volume 25 (TV ignores SetVolume)',s,'setVolume',['25'],'volume',25); s.tv.keys=[]
    J('volume 5',s,'setVolume',[5],'volume',5); s.tv.keys=[]; J('volume 60 (over 30 steps)',s,'setVolume',[60],'volume',60); chk 'no overshoot',s.tv.vol==60; s.tv.keys=[]
    J('volume up',s,'volumeUp',[],'volume',61); s.tv.keys=[]
    J('Netflix',s,'launchApp',['org.tizen.netflix-app'],'channelName','netflix-app')
    J('Disney Plus (second id)',s,'launchApp',['MCmYXNxgcu.DisneyPlus'],'channelName','DisneyPlus')
    J('YouTube',s,'launchApp',['9Ur5IzDKqV.TizenYouTube'],'channelName','TizenYouTube')
    J('TV guide',s,'launchApp',['org.tizen.epg'],'channelName','epg'); s.tv.keys=[]
    J('live TV',s,'setInputSource',['dtv'],'channelName','Live TV'); s.tv.keys=[]
    J('channel 60',s,'setChannel',['60'],'channel',60); chk 'channel keys in order',s.tv.keys==['6','0','ENTER'],s.tv.keys; s.tv.keys=[]
    s.call('launchApp','rJeHak5zRg.Spotify'); s.run(20000); chk 'app not installed: says so, claims nothing', s.attrs.channelName!='Spotify'&&s.logs.any{it.contains('did not open')}, s.logs[-1]
    s.tv.keys=[]; J('off',s,'off',[],'switch','off'); chk 'one POWER press',s.tv.keys==['POWER'],s.tv.keys; s.tv.keys=[]
    J('off when already off',s,'off',[],'switch','off'); chk 'no key sent',s.tv.keys==[]
    J('on from standby',s,'on',[],'switch','on'); chk 'really on',s.tv.on; s.tv.keys=[]
    J('on when already on',s,'on',[],'switch','on'); chk 'no key sent ',s.tv.keys==[]&&s.tv.on
    s=fresh{it.tv.on=false;it.tv.deep=true}; J('on from deep standby (Wake-on-LAN)',s,'on',[],'switch','on'); chk 'still on after',s.tv.on,"wol=${s.tv.wol}"
    [0,60,150,300,390,700].each{w-> s=fresh(); s.call('sendKey','6'); s.run(360+w); s.call('sendKey','0'); s.run(4000); chk "second key ${w}ms after the first is sent",s.tv.keys==['6','0'],s.tv.keys }
    s=fresh{it.dv=[:];it.state=[:];it.tv.on=false;it.tv.deep=true;it.tv.paired=false}; chk 'new TV, asleep: no crash',s.dv.tokenSupport==null; s.call('on'); double d2=s.until(60000){s.attrs.switch=='on'}; chk 'new sleeping TV: woken, set up, paired, on',d2>0&&s.tv.on&&s.dv.tokenSupport=='true'&&s.state.token=='777',"${d2}s ${s.logs}"
    s=fresh{it.dv=[:];it.arp=null;it.tv.on=false;it.tv.deep=true}; s.logs=[]; s.call('on'); s.run(60000); chk 'no MAC anywhere: says so',s.logs.any{it.contains('MAC address is not known')}
    s.tv.deep=false; s.tv.on=true; s.call('onPoll'); s.run(3000); chk 'sets itself up when turned on with the remote',s.dv.alternateWolMac=='AABBCCDDEEFF'&&s.attrs.switch=='on'
    s=fresh(); s.tv.app='111299001912'; s.call('setChannel',56); s.run(6000); chk 'channel from inside an app',s.tv.app==null&&s.attrs.channel==56
    s=fresh{it.tv.volDirect=true}; J('volume 40 (TV accepts SetVolume)',s,'setVolume',[40],'volume',40); chk 'no volume keys',s.tv.keys==[]
    s=fresh{it.tv.muteUpnp=false}; J('mute (TV ignores SetMute)',s,'mute',[],'mute','muted')
    s=fresh(); s.call('liveTv'); s.run(300); s.call('setChannel',60); s.run(20000); chk 'second command does not wipe the first',s.tv.keys==['GUIDE','ENTER','6','0','ENTER'],s.tv.keys
    s=fresh(); s.tv.dropWs=1; s.call('home'); s.run(12000); chk 'lost connection is retried once',s.tv.keys==['HOME'],s.logs
    s=fresh(); s.tv.dropWs=9; s.call('home'); s.run(30000); chk 'dead connection is reported',s.tv.keys==[]&&s.logs.any{it.contains('not sent')},s.logs; s.tv.dropWs=0; s.call('home'); s.run(3000); chk 'and works again afterwards',s.tv.keys==['HOME']
    s=fresh(); s.tv.dropHttp=1; s.call('onPoll'); s.run(9000); chk 'one missed poll is not "off"',s.attrs.switch=='on'
    s.tv.deep=true; 5.times{s.call('onPoll'); s.run(9000)}; chk 'unreachable: off, then offline',s.attrs.switch=='off'&&s.attrs.healthStatus=='offline'
    s=fresh{it.state=[:];it.tv.paired=false}; s.call('webSocketOpen'); s.run(12000); chk 'pairing waits for Allow',s.state.token=='777',s.logs
    s=fresh{it.state=[:];it.tv.paired=false;it.tv.allow=false}; s.call('home'); s.run(9000); chk 'refused pairing is reported',s.logs.any{it.contains('refused')},s.logs
    s=fresh(); s.call('off'); s.run(200); s.call('on'); s.run(16000); chk 'off then on straight away ends on',s.tv.on&&s.attrs.switch=='on',"tv.on=${s.tv.on} ${s.tv.keys}"
    s=fresh{it.tv.on=false}; s.call('on'); s.run(200); s.call('off'); s.run(20000); chk 'on then off straight away ends off',!s.tv.on&&s.attrs.switch=='off',"${s.tv.keys}"
    for(w in [200,900,1700,2600,4000]){ s=fresh(); s.call('off'); s.run(w); s.call('off'); s.run(16000); chk "off said twice, ${w}ms apart, stays off",!s.tv.on&&s.attrs.switch=='off'&&s.tv.keys==['POWER'],"${s.tv.keys}" }
    s=fresh(); s.tv.app='3201907018807'; s.call('launchApp','netflix'); s.run(6000); s.call('presetCreate','1'); s.call('home'); s.tv.app=null; s.run(1000); s.call('onPoll'); s.run(3000); chk 'app left with the remote is noticed',s.attrs.channelName==' '
    s.call('push',51); s.run(6000); chk 'preset opens app',s.attrs.channelName=='netflix-app'
    s=fresh(); s.cmds.minus(['setChannel','launchApp','remoteControl','sendKey','sendKeyHold','channelSet','appOpenByName','presetCreate','presetExecute','presetCreateTv']).each{ s.call(it); s.run(25000) }
    ["OK","UP","DOWN","LEFT","RIGHT","BACK","MENU","HOME","PLAY","PAUSE","REWIND","FASTFORWARD","STOP","CHANNELUP","CHANNELDOWN","VOLUMEUP","VOLUMEDOWN","MUTETOGGLE"].each{s.call('remoteControl',it);s.run(3000)}
    (1..60).each{s.call('push',it);s.run(9000)}; s.call('sendKeyHold','LEFT',500); s.run(2000); s.settings.findAppCodes='find'; s.call('updated'); s.run(200000)
    chk 'every command and button runs without an exception',true, s.logs.findAll{it.contains('scan finished')}
    [false,true].each{dir-> def m=dir?'direct':'keys'
      s=fresh{it.tv.volDirect=dir}; s.call('setVolume',18); s.run(8000); s.tv.dropKeys=1; J("volume up, first key press lost ($m)",s,'volumeUp',[],'volume',19); s.tv.dropKeys=0
      s.call('volumeDown'); s.run(9000); chk "volume down ($m)",s.tv.vol==18&&s.attrs.volume==18
      for(g in [0,40,200,700]){ s.tv.vol=20; 5.times{s.call('volumeUp'); s.run(g)}; s.run(15000); chk "5 presses ${g}ms apart ($m)",s.tv.vol==25&&s.attrs.volume==25,"vol=${s.tv.vol}" }
      s.tv.keys=[]; s.call('volumeUp'); s.call('volumeDown'); s.run(9000); chk "up then down cancels ($m)",s.tv.vol==25
      s.tv.vol=20; s.call('setVolume',15); s.run(400); s.call('setVolume',10); s.run(12000); chk "second setVolume while the first runs ($m)",s.tv.vol==10&&s.attrs.volume==10,"vol=${s.tv.vol} keys=${s.tv.keys}"
      s.tv.vol=0; s.call('volumeDown'); s.run(9000); chk "never below 0 ($m)",s.tv.vol==0&&!s.state.volTarget }
    s=fresh(); s.call('setVolume',18); s.run(8000); s.tv.dropWs=9; s.call('volumeUp'); s.run(30000); s.tv.dropWs=0; s.call('volumeUp'); s.run(9000); chk 'works at once after a dead connection',s.tv.vol==19,"vol=${s.tv.vol}"
    s=fresh(); s.call('mute'); s.run(5000); s.tv.keys=[]; s.call('volumeUp'); s.run(5000); chk 'muted: the TV key is used',s.tv.keys==['VOLUP']
    def ms={Sim z,int n->z.run(n)}
    s=fresh(); long c0=s.t; s.call('setChannel',156); double cd=s.until(9000){s.attrs.channel==156}; chk 'channel 156 in one go',s.tv.keys==['1','5','6','ENTER']&&cd>0&&cd<2.5,"${cd}s"
    s=fresh(); s.tv.dropWs=1; s.call('setChannel',56); s.run(12000); chk 'channel retried whole, once',s.tv.keys==['5','6','ENTER']
    s=fresh(); s.tv.keys=[]; s.call('duckOn'); s.run(400); chk 'duck: muted, not reported',s.tv.mute&&s.attrs.mute=='unmuted'; s.call('onPoll'); s.run(3000); chk 'duck: a poll does not report it',s.attrs.mute=='unmuted'
    s.call('duckOff'); s.run(200); chk 'duck: sound back at once',!s.tv.mute; s.run(3000); chk 'duck: done, no keys',s.state.ducked==null&&s.tv.keys==[]
    s.call('duckOn'); s.run(19000); chk 'duck: still muted at 19 s',s.tv.mute; s.run(3000); chk 'duck: undone by itself',!s.tv.mute&&s.state.ducked==null
    s.call('duckOn'); s.call('duckOff'); s.run(3000); chk 'duck on and off at once',!s.tv.mute
    s.call('duckOn'); s.run(500); s.call('duckOff'); s.run(100); s.call('duckOn'); s.run(3000); chk 'duck again while restoring',s.tv.mute; s.call('duckOff'); s.run(3000); chk '... and back',!s.tv.mute
    s.call('mute'); s.run(4000); s.call('duckOn'); s.run(500); s.call('duckOff'); s.run(3000); chk 'already muted: left muted',s.tv.mute&&s.attrs.mute=='muted'; s.call('unmute'); s.run(4000)
    s.call('duckOn'); s.run(500); s.call('mute'); s.run(60); s.call('duckOff'); s.run(25000); chk 'mute asked for while ducked stays',s.tv.mute&&s.attrs.mute=='muted'; s.call('unmute'); s.run(4000)
    s.call('duckOn'); s.run(500); s.call('duckOff'); s.run(20); s.call('mute'); s.run(5000); chk 'mute asked for right after stays',s.tv.mute&&s.attrs.mute=='muted'; s.call('unmute'); s.run(4000)
    s.call('duckOn'); s.run(500); s.call('duckOff'); s.call('setVolume',s.tv.vol-5); int want=s.tv.vol-5; s.run(9000); chk 'volume after a duck',s.tv.vol==want&&!s.tv.mute&&s.attrs.volume==want
    s.call('duckOn'); s.run(500); s.call('off'); s.run(12000); chk 'off while ducked',!s.tv.on&&!s.tv.mute; s.call('duckOn'); s.run(3000); chk 'TV off: left alone',s.state.ducked==null&&!s.tv.mute
    s=fresh(); s.call('duckOn'); s.run(500); s.call('initialize'); s.tv.deep=true; s.run(20000); s.tv.deep=false; s.run(8000); 3.times{s.call('onPoll'); s.run(20000)}; chk 'hub restarted while ducked: sound comes back',!s.tv.mute&&s.state.ducked==null,s.state.ducked
    println "\nFAILED: $bad" } }
