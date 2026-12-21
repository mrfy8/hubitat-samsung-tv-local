/*	=========================================================================================
Samsung TV Remote Local v3
	Derived from Dave Gutheinz's "Samsung TV Remote" 2.3.9b, via local fork v2.
	Copyright 2022 Dave Gutheinz
	License: https://github.com/DaveGut/HubitatActive/blob/master/KasaDevices/License.md

	Fully local. No SmartThings. Written for the QA85QN90D (Tizen), usable on other Tizen sets.

CHANGES FROM v2
a.	Same command and attribute names as the Replica TV driver, so Jarvis, homedash and rules
	work unchanged: setChannel, launchApp, setInputSource, setLevel, remoteControl, and the
	channel, channelName, mediaInputSource and healthStatus attributes.
b.	The "close" command is gone. Jarvis treats any device with a "close" command as a door.
c.	One send queue. In v2 a second command replaced the keys still waiting from the first.
d.	A connection the TV never answers is noticed, retried once and then logged. In v2 it was
	lost with no error.
e.	switch only ever shows what the TV reports. v2 set it before the TV had done anything.
f.	One missed poll no longer reads as "off". on() and off() no longer block the driver.
g.	setVolume tries the TV's own SetVolume first and remembers if the TV ignores it, then
	steps in batches until on target. v2 refused any change of more than 30.
h.	launchApp confirms the app is really on screen before reporting it.
i.	setChannel just sends the number: the TV leaves an app by itself when it gets one.

CHANGES IN 3.1.0, from testing on the QA85QN90D
a.	on(): Wake-on-LAN only brings a sleeping TV back to standby. POWER is now sent as well.
b.	Apps are opened by their number id first. The TV accepts the long ids without opening them.
c.	A key sent within 0.4 s of the one before could wait until the next command. Fixed.
d.	setChannel no longer goes to live TV first.
e.	A TV that was off when it was added sets itself up when it first answers, and can be
	turned on before that (its MAC address is looked up from its IP address).

CHANGES IN 3.1.1
a.	volumeUp and volumeDown read the volume, set it one higher or lower and check it. A single
	press of the TV's volume key was sometimes missed. Quick repeats add up.
b.	The connection stays open 0.3 s after a key (was 0.1 s), so the TV has time to take it.
c.	A new volume asked for while the last one is still being set changes the target, instead of
	starting a second run beside it.

CHANGES IN 3.1.2
a.	setChannel sends the whole number and ENTER over one connection (about 1 s, was 3 s). The gap
	between the digits is a preference.
b.	duckOn and duckOff: mutes the TV while a voice satellite listens, and puts the sound back.
	Sent by Jarvis's device control. A TV that is off or already muted is left alone, the mute
	attribute does not change, and the sound comes back by itself after 20 s.

Not possible locally: picture mode, sound mode, and reading which channel is on. The channel
attribute is the last channel sent from here.
=========================================================================================*/
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import groovy.transform.Field

def version() { return "local-3.1.2" }

//	App ids by name, for appOpenByName.
@Field static final Map APP_IDS = [
	"netflix": "org.tizen.netflix-app",
	"prime video": "org.tizen.primevideo",
	"disney plus": "MCmYXNxgcu.DisneyPlus",
	"youtube": "9Ur5IzDKqV.TizenYouTube",
	"spotify": "rJeHak5zRg.Spotify",
	"samsung tv plus": "HEPsqFNie0.tvplusstandalone",
	"xbox": "GHI3a0zMSx.XboxGamePass",
	"geforce now": "w0wZu3xkQq.GeForceNOW",
	"browser": "org.tizen.browser",
	"tv guide": "org.tizen.epg"]

//	Number ids for the same apps. These are tried first.
@Field static final Map APP_ALT = [
	"org.tizen.netflix-app": "3201907018807",
	"org.tizen.primevideo": "3201910019365",
	"MCmYXNxgcu.DisneyPlus": "3201901017640",
	"9Ur5IzDKqV.TizenYouTube": "111299001912",
	"rJeHak5zRg.Spotify": "3201606009684",
	"HEPsqFNie0.tvplusstandalone": "3201710015067",
	"org.tizen.browser": "3202010022079"]

@Field static final String NO_TOKEN = "12345678"
@Field static final Integer BURST_MAX = 60
@Field static final Integer QUEUE_MAX = 60
@Field static final Integer WS_LINGER = 300
@Field static final Integer DUCK_MAX = 20

metadata {
	definition (name: "Samsung TV Remote Local v3",
				namespace: "davegut",
				author: "David Gutheinz / local fork",
				singleThreaded: true,
				importUrl: ""
			   ){
		capability "Actuator"
		capability "Switch"
		capability "TV"
		capability "AudioVolume"
		capability "SwitchLevel"
		capability "MediaInputSource"
		capability "Refresh"
		capability "Initialize"
		capability "Configuration"
		capability "PushableButton"
		capability "Variable"

		//	Same as the Replica driver (what Jarvis sends)
		command "setChannel", [[name: "Channel number*", type: "NUMBER"]]
		command "launchApp", [[name: "App id*", type: "STRING"]]
		command "remoteControl", [[name: "Key*", type: "ENUM", constraints: [
			"OK","UP","DOWN","LEFT","RIGHT","BACK","MENU","HOME","PLAY","PAUSE","REWIND",
			"FASTFORWARD","STOP","CHANNELUP","CHANNELDOWN","VOLUMEUP","VOLUMEDOWN","MUTETOGGLE"]]]
		//	Connection
		command "webSocketOpen"
		command "webSocketClose"
		//	Keys
		command "sendKey", [[name: "Key (without KEY_ prefix)*", type: "STRING"]]
		command "sendKeyHold", [[name: "Key*", type: "STRING"], [name: "Hold ms", type: "NUMBER"]]
		command "arrowLeft"
		command "arrowRight"
		command "arrowUp"
		command "arrowDown"
		command "enter"
		command "exit"
		command "Return"
		command "numericKeyPad"
		command "home"
		command "menu"
		command "guide"
		command "channelList"
		//	Sources
		command "sourceSetOSD"
		command "sourceToggle"
		command "liveTv"
		command "liveTvSource"
		//	Channels
		command "channelSet", [[name: "Channel number*", type: "STRING"]]
		command "previousChannel"
		//	Transport
		command "play"
		command "pause"
		command "stop"
		command "fastBack"
		command "fastForward"
		//	Volume
		command "getVolumeState"
		command "duckOn"
		command "duckOff"
		//	Apps
		command "appOpenByName", [[name: "App name*", type: "STRING"]]
		command "appClose"
		//	Presets
		command "presetUpdateNext"
		command "presetCreate", [[name: "Preset Number*", type: "ENUM",
			constraints: ["1","2","3","4","5","6","7","8","9","10"]]]
		command "presetExecute", [[name: "Preset Number*", type: "ENUM",
			constraints: ["1","2","3","4","5","6","7","8","9","10"]]]
		command "presetCreateTv", [[name: "Preset Number*", type: "ENUM",
			constraints: ["1","2","3","4","5","6","7","8","9","10"]],
			[name: "tvChannel*", type: "STRING"], [name: "tvChannelName", type: "STRING"]]
		//	Ambient / Art
		command "ambientMode"
		command "artMode"

		attribute "healthStatus", "enum", ["online", "offline"]
		attribute "channelName", "string"
		attribute "wsStatus", "string"
		attribute "artModeStatus", "string"
		attribute "nowPlaying", "string"
		attribute "appName", "string"
		attribute "appId", "string"
		attribute "tvChannel", "string"
		attribute "tvChannelName", "string"
		attribute "presetUpdateNext", "string"
	}
	preferences {
		input ("deviceIp", "text", title: "Samsung TV IP address", defaultValue: "")
		if (deviceIp) {
			input ("tvPwrOnMode", "enum", title: "TV Startup Display",
				   options: ["ART_MODE", "Ambient", "none"], defaultValue: "none")
			input ("liveTvRoute", "enum", title: "How to get to live TV",
				   options: ["GUIDE", "SOURCE"], defaultValue: "GUIDE")
			input ("wolMac", "text", title: "TV's Wi-Fi MAC address (only if it cannot be found by itself)",
				   defaultValue: "")
			input ("keyDelay", "enum", title: "Delay between keys in a sequence (ms)",
				   options: ["200", "300", "400", "600", "800"], defaultValue: "400")
			input ("menuDelay", "enum",
				   title: "Delay after GUIDE / SOURCE before ENTER (ms)",
				   options: ["1500", "2000", "2500", "3000", "4000"], defaultValue: "2500")
			input ("digitGap", "enum", title: "Gap between channel digits (ms)",
				   options: ["150", "200", "250", "350", "500"], defaultValue: "250")
			input ("volStepGap", "enum", title: "Gap between volume steps (ms)",
				   options: ["80", "100", "150", "200", "300"], defaultValue: "100")
			input ("upnpPort", "text", title: "UPnP RenderingControl port", defaultValue: "9197")
			input ("findAppCodes", "enum", title: "Scan for App Codes (takes several minutes)",
				   options: ["off", "startOver", "find"], defaultValue: "off")
			input ("logEnable", "bool",
				   title: "Enable debug logging for 30 minutes", defaultValue: false)
			input ("infoLog", "bool", title: "Enable information logging", defaultValue: true)
		}
		input ("pollInterval","enum", title: "Power Polling Interval (seconds)",
			   options: ["off", "10", "20", "30", "60"], defaultValue: "60")
	}
}


// =========================================================================
// ===== INSTALL / UPDATE ==================================================
// =========================================================================

def installed() {
	state.token = NO_TOKEN
	runIn(1, "updated")
}

//	Runs at hub start-up too.
def initialize() {
	unschedule()
	resetConnection()
	["powerTarget", "powerSentFor", "powerSentAt", "powerPresses", "volTarget", "volNudge", "muteTarget", "appWanted"].each { state.remove(it) }
	//	left over from v2
	["wsPayloads", "wsGap", "wsHold", "nextDelay", "currentFunction", "expectedClose",
	 "volumeTarget", "volumeAttempt", "lastKnownVolume"].each { state.remove(it) }
	if (!state.token) { state.token = NO_TOKEN }
	if (state.appData == null) { state.appData = [:] }
	state.pollMiss = 0
	setAttr("numberOfButtons", 60)
	setAttr("supportedInputs", JsonOutput.toJson(["dtv", "HDMI", "HDMI1", "HDMI2", "HDMI3", "HDMI4"]))
	if (!deviceIp) {
		logWarn("enter the TV's IP address and Save Preferences")
		return
	}
	if (logEnable) { runIn(1800, "debugLogOff") }
	setOnPollInterval()
	runIn(2, "onPoll")
}

def updated() {
	state.remove("volMode")
	initialize()
	if (!deviceIp) { return }
	updateDataValue("driverVersion", version())
	configure()
	updateAppCodes()
}

def setOnPollInterval() {
	String interval = pollInterval ?: "60"
	if (interval == "60") {
		runEvery1Minute("onPoll")
	} else if (interval != "off") {
		schedule("0/${interval} * * * * ?", "onPoll")
	}
}

def configure() {
	if (!deviceIp) { return }
	asynchttpGet("configureParse", [uri: "http://${deviceIp}:8001/api/v2/", timeout: 6])
}

def configureParse(resp, data) {
	Map dev = readDevice(resp)
	if (dev == null) {
		logWarn("no answer from ${deviceIp}. It will be set up when the TV is next turned on.")
		return
	}
	setUp(dev)
	applyPower(powerOf(dev))
}

def setUp(Map dev) {
	String mac = (dev.wifiMac ?: "").toString()
	if (mac) {
		String plainMac = mac.replaceAll("[^0-9A-Fa-f]", "").toUpperCase()
		updateDataValue("deviceMac", mac)
		updateDataValue("alternateWolMac", plainMac)
		if (device.deviceNetworkId != plainMac) {
			try {
				device.setDeviceNetworkId(plainMac)
			} catch (err) {
				logWarn("another device already uses network id ${plainMac}")
			}
		}
	}
	String model = (dev.model ?: "").toString()
	if (model.length() >= 2) { updateDataValue("modelYear", "20" + model.substring(0, 2)) }
	updateDataValue("modelName", (dev.modelName ?: "").toString())
	updateDataValue("frameTv", (dev.FrameTVSupport ?: "false").toString())
	updateDataValue("tokenSupport", (dev.TokenAuthSupport ?: "false").toString())
	String duid = (dev.duid ?: "").toString()
	updateDataValue("uuid", duid.startsWith("uuid:") ? duid.substring(5) : duid)
	logInfo("configured: ${getDataValue('modelName')}, year ${getDataValue('modelYear')}, " +
			"token ${getDataValue('tokenSupport')}, frame ${getDataValue('frameTv')}")
}


// =========================================================================
// ===== POWER AND HEALTH ==================================================
// =========================================================================

//	The TV's "device" record, or null when it did not answer.
def readDevice(resp) {
	try {
		if (resp.hasError() || resp.status != 200) { return null }
		return new JsonSlurper().parseText(resp.data)?.device
	} catch (err) {
		return null
	}
}

//	Sets that leave PowerState out only answer while they are on.
String powerOf(Map dev) {
	if (dev == null) { return "miss" }
	if (dev.PowerState == null) { return "on" }
	return (dev.PowerState.toString() == "on") ? "on" : "off"
}

def onPoll() {
	if (!deviceIp) { return }
	asynchttpGet("onPollParse", [uri: "http://${deviceIp}:8001/api/v2/", timeout: 5])
}

//	A TV that was off when it was added has not been set up yet.
def setUpIfNew(Map dev) {
	if (dev != null && getDataValue("tokenSupport") == null) { setUp(dev) }
}

def onPollParse(resp, data) {
	Map dev = readDevice(resp)
	String power = powerOf(dev)
	setUpIfNew(dev)
	applyPower(power)
	if (power == "on") {
		duckOverdue()
		getVolumeState()
		checkApp()
	}
}

//	The only place that sets switch and healthStatus, from what the TV answered.
def applyPower(String power) {
	if (power == "miss") {
		state.pollMiss = (state.pollMiss ?: 0) + 1
		if (state.pollMiss == 2) { setSwitch("off") }
		if (state.pollMiss == 5) { setAttr("healthStatus", "offline") }
		return
	}
	state.pollMiss = 0
	setAttr("healthStatus", "online")
	setSwitch(power)
}

def setSwitch(String value) {
	if (device.currentValue("switch") == value) { return }
	sendEvent(name: "switch", value: value, descriptionText: "${device.displayName} was turned ${value}")
	logInfo("was turned ${value}")
	if (value == "on") {
		runIn(4, "getVolumeState")
		runIn(5, "setPowerOnMode")
	} else {
		clearMedia()
	}
}

def on() { startPower("on") }
def off() {
	duckOff()
	startPower("off")
}

def startPower(String target) {
	if (!deviceIp) { logWarn("no IP address set"); return }
	logInfo("turning ${target}")
	state.powerTarget = target
	state.powerPresses = 0
	//	first thing, as a sleeping TV takes seconds to answer. It does nothing to one that is awake.
	if (target == "on" && device.currentValue("switch") != "on") { sendWol() }
	readPowerThen("powerStart", 1)
}

def readPowerThen(String callback, Integer n) {
	asynchttpGet(callback, [uri: "http://${deviceIp}:8001/api/v2/", timeout: 2], [n: n])
}

//	Reads the real state first: POWER is a toggle, so it is only sent when it is needed.
def powerStart(resp, data) {
	String target = state.powerTarget
	if (target == null) { return }
	Map dev = readDevice(resp)
	setUpIfNew(dev)
	String power = powerOf(dev)
	if (powerMoving()) {
		//	POWER was pressed moments ago and the TV has not finished: watch it, do not press again
		runInMillis(1000, "powerCheck", [data: [n: 1]])
		return
	}
	if (power == target) {
		applyPower(power)
		state.remove("powerTarget")
		return
	}
	if (power == "miss") {
		if (target == "on") {
			logDebug("asleep, waiting for it to wake")
		} else if ((data?.n ?: 1) < 2) {
			readPowerThen("powerStart", 2)
			return
		} else {
			setSwitch("off")
			state.remove("powerTarget")
			logInfo("off: the TV does not answer, so it is already off")
			return
		}
	} else {
		pressPower(target)
	}
	runInMillis(1000, "powerCheck", [data: [n: 1]])
}

def pressPower(String target) {
	state.powerSentFor = target
	state.powerSentAt = now()
	state.powerPresses = (state.powerPresses ?: 0) + 1
	//	keys still waiting are dropped. A Frame needs a long press to really go off.
	state.keyQueue = []
	if (target == "off" && getDataValue("frameTv") == "true") {
		queueItems([[key: "POWER", hold: 3000]])
	} else {
		queueItems([[key: "POWER"]])
	}
}

//	The TV still reports its old state for a few seconds after POWER is pressed.
Boolean powerMoving() { return now() - (state.powerSentAt ?: 0) < 5000 }

def powerCheck(data) {
	if (state.powerTarget != null) { readPowerThen("powerCheckParse", (data?.n ?: 1) as Integer) }
}

def powerCheckParse(resp, data) {
	String target = state.powerTarget
	if (target == null) { return }
	Integer n = (data?.n ?: 1) as Integer
	Map dev = readDevice(resp)
	setUpIfNew(dev)
	String power = powerOf(dev)
	//	the last press was for the opposite ("off", then "on" straight away): let it finish first
	Boolean opposite = state.powerSentFor != null && state.powerSentFor != target
	if (opposite && powerMoving()) {
		runInMillis(1000, "powerCheck", [data: [n: n]])
		return
	}
	if (power == target || (power == "miss" && target == "off" && n >= 2)) {
		if (power == "miss") { setSwitch("off") } else { applyPower(power) }
		state.remove("powerTarget")
		return
	}
	if (power != "miss") {
		//	it answers but is not there yet: a TV woken by Wake-on-LAN sits in standby until POWER
		if (!powerMoving() && (state.powerPresses ?: 0) < 2) { pressPower(target) }
	} else if (target == "on") {
		//	harmless to a TV that is already on. A TV just turned off leaves the Wi-Fi for a while.
		sendWol()
	}
	if (n >= 18) {
		state.remove("powerTarget")
		logWarn("the TV did not turn ${target}")
		runIn(1, "onPoll")
		return
	}
	runInMillis(1000, "powerCheck", [data: [n: n + 1]])
}

def sendWol() {
	String mac = getDataValue("alternateWolMac") ?: wolMac
	if (!mac) {
		try { mac = getMACFromIP(deviceIp) } catch (err) { logDebug("MAC address lookup failed") }
	}
	mac = (mac ?: "").replaceAll("[^0-9A-Fa-f]", "").toUpperCase()
	if (mac.length() != 12) {
		logWarn("the TV's MAC address is not known. Enter it in Preferences, or turn the TV on once.")
		return
	}
	String cmd = "FFFFFFFFFFFF" + (mac * 16)
	["255.255.255.255:7", "255.255.255.255:9", "${deviceIp}:9".toString()].each { dest ->
		sendHubCommand(new hubitat.device.HubAction(
			cmd,
			hubitat.device.Protocol.LAN,
			[type: hubitat.device.HubAction.Type.LAN_TYPE_UDPCLIENT,
			 destinationAddress: dest,
			 encoding: hubitat.device.HubAction.Encoding.HEX_STRING]))
	}
	logDebug("sent Wake-on-LAN")
}

def setPowerOnMode() {
	if (tvPwrOnMode == "ART_MODE") {
		artMode()
	} else if (tvPwrOnMode == "Ambient") {
		ambientMode()
	}
}

//	What is on screen, as far as this driver knows. Each attribute is set once per call.
//	media: channelName, chan (channel number), appId, appName, source
def setMedia(Map media = [:]) {
	String chan = media.chan
	setAttr("channel", chan ? chan.toInteger() : 0)
	setAttr("tvChannel", chan ?: " ")
	setAttr("tvChannelName", " ")
	setAttr("appId", media.appId ?: " ")
	setAttr("appName", media.appName ?: " ")
	setAttr("channelName", media.channelName ?: " ")
	setAttr("nowPlaying", media.channelName ?: " ")
	if (media.source) { setAttr("mediaInputSource", media.source) }
}

def clearMedia() { setMedia() }

def refresh() { onPoll() }

def setVariable(valueString) { sendEvent(name: "variable", value: valueString) }


// =========================================================================
// ===== WEBSOCKET - one queue, one connection per item ====================
// =========================================================================
//	An item is a Map:
//		key    key name without KEY_           cmd    Click (default)
//		keys   several key names, sent in one connection
//		hold   ms between Press and Release    count  repeats inside one connection
//		raw    a whole message to send         chan   remote (default) or frameArt
//		delay  ms to wait before the next one  done   method to run after it is sent

Integer defaultKeyDelay() { return (keyDelay ?: "400").toInteger() }
Integer menuDelayMs() { return (menuDelay ?: "2500").toInteger() }
Integer digitGapMs() { return (digitGap ?: "250").toInteger() }
Integer volGapMs() { return (volStepGap ?: "100").toInteger() }

def queueItems(List items, Boolean front = false) {
	List queue = state.keyQueue ?: []
	if (queue.size() + items.size() > QUEUE_MAX) {
		logWarn("too many keys waiting. Ignored the newest.")
		return
	}
	state.keyQueue = front ? (items + queue) : (queue + items)
	if (state.current != null && now() - (state.currentAt ?: 0) < 45000) { return }
	//	always scheduled here: after the last item nothing else is waiting to send this one
	runInMillis(Math.max(10L, (state.waitUntil ?: 0) - now()), "sendNext")
}

def sendNext() {
	if (state.current != null && now() - (state.currentAt ?: 0) < 45000) { return }
	List queue = state.keyQueue ?: []
	if (queue.size() == 0) { return }
	Map item = queue[0]
	state.keyQueue = queue.drop(1)
	wsConnect(item)
}

def wsConnect(Map item) {
	Boolean secure = getDataValue("tokenSupport") == "true"
	Boolean paired = !secure || (state.token && state.token != NO_TOKEN)
	String name = "SHViaXRhdCBTYW1zdW5nIFJlbW90ZQ=="
	String chan = (item.chan == "frameArt") ? "com.samsung.art-app" : "samsung.remote.control"
	String url = secure ?
		"wss://${deviceIp}:8002/api/v2/channels/${chan}?name=${name}&token=${state.token}" :
		"ws://${deviceIp}:8001/api/v2/channels/${chan}?name=${name}"
	state.current = item
	state.currentAt = now()
	//	an unpaired TV answers only once "Allow" is pressed on its screen
	if (!paired) { logWarn("not paired yet: choose Allow on the TV screen") }
	runInMillis(paired ? 7000 : 35000, "wsTimeout")
	try {
		interfaces.webSocket.connect(url, ignoreSSLIssues: true)
	} catch (err) {
		itemFailed("could not connect")
	}
}

def wsTimeout() { itemFailed("no answer from the TV") }

//	Only called for an item that has not been sent, so a retry can never press a key twice.
def itemFailed(String reason, Boolean retry = true) {
	Map item = state.current
	if (item == null) { return }
	unschedule("wsTimeout")
	state.remove("current")
	try { interfaces.webSocket.close() } catch (err) { }
	setAttr("wsStatus", "closed-failure")
	Integer tries = (item.tries ?: 0) as Integer
	if (retry && tries < 1) {
		item.tries = tries + 1
		state.keyQueue = [item] + (state.keyQueue ?: [])
		state.waitUntil = now() + 1000
		runInMillis(1000, "sendNext")
		logDebug("${reason}, trying again")
	} else {
		state.keyQueue = []
		state.remove("volTarget")
		logWarn("${item.key ?: (item.keys ? item.keys.join(' ') : 'message')} not sent: ${reason}")
	}
}

//	Called once the TV confirms the channel is up.
def wsFlush() {
	Map item = state.current
	if (item == null) {
		interfaces.webSocket.close()
		setAttr("wsStatus", "closed")
		return
	}
	unschedule("wsTimeout")
	state.remove("current")
	if (item.raw) {
		interfaces.webSocket.sendMessage(item.raw.toString())
	} else if (item.keys) {
		(item.keys as List).eachWithIndex { k, i ->
			if (i > 0) { pauseExecution(digitGapMs()) }
			interfaces.webSocket.sendMessage(keyPayload("KEY_" + k, "Click"))
		}
	} else if (item.key) {
		String key = "KEY_" + item.key.toString().toUpperCase()
		if (item.hold) {
			interfaces.webSocket.sendMessage(keyPayload(key, "Press"))
			pauseExecution(item.hold as Integer)
			interfaces.webSocket.sendMessage(keyPayload(key, "Release"))
		} else {
			Integer count = (item.count ?: 1) as Integer
			for (int i = 0; i < count; i++) {
				if (i > 0) { pauseExecution(volGapMs()) }
				interfaces.webSocket.sendMessage(keyPayload(key, (item.cmd ?: "Click").toString()))
			}
		}
	}
	pauseExecution(WS_LINGER)
	interfaces.webSocket.close()
	setAttr("wsStatus", "closed")
	if (item.done) { runInMillis(600, item.done.toString()) }
	Integer wait = (item.delay ?: defaultKeyDelay()) as Integer
	state.waitUntil = now() + wait
	if ((state.keyQueue ?: []).size() > 0) { runInMillis(wait, "sendNext") }
	logDebug("sent ${item.key ?: 'message'}${item.count ? ' x ' + item.count : ''}")
}

String keyPayload(String key, String cmd) {
	return JsonOutput.toJson([method: "ms.remote.control",
							  params: [Cmd: cmd, DataOfCmd: key, Option: "false",
									   TypeOfRemote: "SendRemoteKey"]])
}

def resetConnection() {
	unschedule("wsTimeout")
	unschedule("sendNext")
	state.remove("current")
	state.remove("volTarget")
	state.keyQueue = []
	state.waitUntil = 0
	try { interfaces.webSocket.close() } catch (err) { }
	setAttr("wsStatus", "closed")
}

//	Connects and sends nothing: use it to pair, or to test the connection.
def webSocketOpen() { queueItems([[test: true, done: "connectionOk"]]) }
def webSocketClose() { resetConnection() }
def connectionOk() { logInfo("connection to the TV works") }

def webSocketStatus(String message) {
	logDebug("webSocketStatus: ${message}")
	if (message == "status: open") {
		setAttr("wsStatus", "open")
	} else if (message.startsWith("failure")) {
		itemFailed(message)
	}
}

def parse(String resp) {
	Map data
	try {
		data = new JsonSlurper().parseText(resp)
	} catch (err) {
		logDebug("message not understood")
		return
	}
	switch (data.event) {
		case "ms.channel.connect":
			String newToken = (data.data instanceof Map) ? data.data.token?.toString() : null
			if (newToken && newToken != state.token) {
				state.token = newToken
				logInfo("paired with the TV")
			}
			wsFlush()
			break
		case "ms.channel.unauthorized":
			state.token = NO_TOKEN
			itemFailed("the TV refused this hub. Allow it under Device Connection Manager on the TV", false)
			break
		case "ms.channel.timeOut":
			itemFailed("nobody chose Allow on the TV screen", false)
			break
		case "d2d_service_message":
			try {
				def msg = new JsonSlurper().parseText(data.data.toString())
				if (msg.event == "artmode_status" || msg.event == "art_mode_changed") {
					setAttr("artModeStatus", (msg.value ?: msg.status).toString())
					state.artModeWs = true
				}
			} catch (err) { logDebug("art message not understood") }
			break
		default:
			logDebug("event: ${data.event}")
	}
}


// =========================================================================
// ===== VOLUME AND MUTE - local UPnP RenderingControl ======================
// =========================================================================

def upnpSend(String action, String argsXml, String callback, Map data = [:]) {
	String urn = "urn:schemas-upnp-org:service:RenderingControl:1"
	String body = "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
		"<s:Envelope s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\" " +
		"xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"><s:Body>" +
		"<u:${action} xmlns:u=\"${urn}\"><InstanceID>0</InstanceID>${argsXml}</u:${action}>" +
		"</s:Body></s:Envelope>"
	Map params = [
		uri: "http://${deviceIp}:${upnpPort ?: '9197'}/upnp/control/RenderingControl1",
		headers: ["SOAPAction": "\"${urn}#${action}\"".toString(),
				  "Content-Type": "text/xml; charset=\"utf-8\""],
		body: body,
		timeout: 5]
	asynchttpPost(callback, params, data)
}

//	The text of one XML element, or null.
String upnpValue(resp, String tag) {
	try {
		if (resp.hasError() || resp.status != 200) { return null }
		String xml = resp.data.toString()
		int start = xml.indexOf("<${tag}>")
		int end = xml.indexOf("</${tag}>")
		if (start < 0 || end < start) { return null }
		return xml.substring(start + tag.length() + 2, end).trim()
	} catch (err) {
		return null
	}
}

def getVolumeState() {
	if (!deviceIp) { return }
	upnpSend("GetVolume", "<Channel>Master</Channel>", "parseGetVolume")
	upnpSend("GetMute", "<Channel>Master</Channel>", "parseGetMute")
}

def setLevel(level, duration = null) { setVolume(level) }

def setVolume(volume) {
	Integer target = Math.max(0, Math.min(100, new BigDecimal(volume.toString()).intValue()))
	Boolean moving = volumeMoving()
	state.remove("volNudge")
	state.volTarget = target
	state.volTries = 0
	logInfo("setting volume to ${target}")
	//	already on its way to another volume: the check that follows picks up the new target
	if (moving) { return }
	state.remove("volBefore")
	volumeVerify()
}

Boolean volumeMoving() { return state.volTarget != null && now() - (state.volAt ?: 0) < 10000 }

def volumeVerify() {
	state.volAt = now()
	upnpSend("GetVolume", "<Channel>Master</Channel>", "parseGetVolume", [forSet: true])
}

def parseGetVolume(resp, data) {
	String text = upnpValue(resp, "CurrentVolume")
	if (text == null || !text.isInteger()) {
		if (data?.forSet) {
			state.remove("volTarget")
			logWarn("volume not set: could not read the TV's volume. Is it on?")
		}
		return
	}
	Integer current = text.toInteger()
	setAttr("volume", current, "%")
	setAttr("level", current, "%")
	if (data?.forSet && state.volTarget != null) { volumeStep(current) }
}

def volumeStep(Integer current) {
	Integer target = state.volTarget as Integer
	Integer delta = target - current
	//	was the TV's own SetVolume just tried? Then it is known from here on whether it works
	if (state.volBefore != null) {
		state.volMode = (current == (state.volBefore as Integer)) ? "keys" : "direct"
		state.remove("volBefore")
		logDebug("volume control on this TV: ${state.volMode}")
	}
	if (delta == 0) {
		state.remove("volTarget")
		return
	}
	state.volTries = (state.volTries ?: 0) + 1
	if (state.volTries > 6) {
		state.remove("volTarget")
		logWarn("volume stopped at ${current}, wanted ${target}")
		return
	}
	if (state.volMode != "keys") {
		if (state.volMode == null) { state.volBefore = current }
		upnpSend("SetVolume", "<Channel>Master</Channel><DesiredVolume>${target}</DesiredVolume>", "parseSetVolume")
	} else {
		queueItems([[key: (delta > 0) ? "VOLUP" : "VOLDOWN",
					 count: Math.min(Math.abs(delta), BURST_MAX), done: "volumeVerify"]])
	}
}

def parseSetVolume(resp, data) { runInMillis(500, "volumeVerify") }

def volumeUp() { volumeNudge(1) }
def volumeDown() { volumeNudge(-1) }

//	One step, made with setVolume so that it is checked. Presses that come in while the volume is
//	being read or set are added together.
def volumeNudge(Integer by) {
	if (volumeMoving()) {
		setVolume((state.volTarget as Integer) + by)
		return
	}
	Boolean reading = state.volNudge != null && now() - (state.volNudgeAt ?: 0) < 6000
	state.volNudge = (reading ? (state.volNudge as Integer) : 0) + by
	if (reading) { return }
	state.volNudgeAt = now()
	upnpSend("GetVolume", "<Channel>Master</Channel>", "parseNudge")
}

def parseNudge(resp, data) {
	if (state.volNudge == null) { return }
	Integer by = state.volNudge as Integer
	state.remove("volNudge")
	if (by == 0) { return }
	String text = upnpValue(resp, "CurrentVolume")
	if (text == null || !text.isInteger() || device.currentValue("mute") == "muted") {
		//	the volume cannot be read, or the sound is muted (the TV's own volume key also unmutes)
		queueItems([[key: (by > 0) ? "VOLUP" : "VOLDOWN", count: Math.min(Math.abs(by), BURST_MAX),
					 done: "getVolumeState"]])
		return
	}
	setVolume(text.toInteger() + by)
}

//	A mute or unmute that was asked for replaces the one made for listening.
def mute() { forgetDuck(); startMute("muted") }
def unmute() { forgetDuck(); startMute("unmuted") }

//	----- muted while a voice satellite listens -----
//	state.ducked: "wanted" (the TV's own mute is being read), "on" (muted by duckOn) or
//	"restoring" (the sound is being put back). Nothing here touches the mute attribute.
def duckOn() {
	if (device.currentValue("switch") != "on" && state.ducked == null) { return }
	state.duckAt = now()
	runIn(DUCK_MAX, "duckOff")
	if (state.ducked == "wanted" || state.ducked == "on") { return }
	if (state.ducked == "restoring") {
		//	it was not muted before, so there is nothing to read
		state.ducked = "on"
		duckSend(1, "duckSent")
		return
	}
	state.ducked = "wanted"
	upnpSend("GetMute", "<Channel>Master</Channel>", "parseDuck")
}

def parseDuck(resp, data) {
	if (state.ducked != "wanted") { return }
	String text = upnpValue(resp, "CurrentMute")
	if (text != "0" && !"false".equalsIgnoreCase(text)) {
		//	muted already, or it does not answer
		forgetDuck()
		return
	}
	state.ducked = "on"
	duckSend(1, "duckSent")
}

def duckSend(Integer mute, String callback) {
	upnpSend("SetMute", "<Channel>Master</Channel><DesiredMute>${mute}</DesiredMute>", callback)
}

def duckSent(resp, data) { }

def duckOff() {
	unschedule("duckOff")
	if (state.ducked == null) { return }
	if (state.ducked == "wanted") { forgetDuck(); return }
	state.ducked = "restoring"
	state.duckAt = now()
	state.duckTries = 1
	duckSend(0, "duckRestored")
}

def duckRestored(resp, data) { if (state.ducked == "restoring") { runInMillis(400, "duckVerify") } }

def duckVerify() {
	if (state.ducked == "restoring") { upnpSend("GetMute", "<Channel>Master</Channel>", "parseDuckVerify") }
}

def parseDuckVerify(resp, data) {
	if (state.ducked != "restoring") { return }
	String text = upnpValue(resp, "CurrentMute")
	if (text == "0" || "false".equalsIgnoreCase(text)) {
		forgetDuck()
	} else if ((state.duckTries ?: 0) < 3) {
		state.duckTries = (state.duckTries ?: 0) + 1
		duckSend(0, "duckRestored")
	} else {
		//	turned off meanwhile, or not answering: onPoll tries again
		logDebug("sound not put back yet")
	}
}

def forgetDuck() {
	unschedule("duckOff")
	state.remove("ducked")
	state.remove("duckAt")
	state.remove("duckTries")
}

//	Anything left muted (the hub restarted, or the TV was turned off meanwhile) gets its sound back.
def duckOverdue() {
	if (state.ducked != null && now() - (state.duckAt ?: 0) > (DUCK_MAX + 5) * 1000L) { duckOff() }
}

def startMute(String target) {
	state.muteTarget = target
	state.muteKeyed = false
	upnpSend("SetMute", "<Channel>Master</Channel><DesiredMute>${target == 'muted' ? 1 : 0}</DesiredMute>", "parseSetMute")
}

def parseSetMute(resp, data) { runInMillis(400, "muteVerify") }

def muteVerify() {
	upnpSend("GetMute", "<Channel>Master</Channel>", "parseGetMute", [forSet: true])
}

def parseGetMute(resp, data) {
	if (!data?.forSet && state.ducked != null) { return }
	String text = upnpValue(resp, "CurrentMute")
	if (text == null) {
		if (data?.forSet) {
			state.remove("muteTarget")
			logWarn("mute not confirmed: could not read it from the TV. Is it on?")
		}
		return
	}
	String current = (text == "1" || text.equalsIgnoreCase("true")) ? "muted" : "unmuted"
	setAttr("mute", current)
	if (!data?.forSet || state.muteTarget == null) { return }
	if (current == state.muteTarget) {
		state.remove("muteTarget")
	} else if (!state.muteKeyed) {
		//	SetMute was ignored: the MUTE key toggles, and the real state is known here
		state.muteKeyed = true
		queueItems([[key: "MUTE", done: "muteVerify"]])
	} else {
		state.remove("muteTarget")
		logWarn("the TV did not change its mute setting")
	}
}


// =========================================================================
// ===== CHANNELS AND SOURCES ==============================================
// =========================================================================

def setChannel(channel) {
	String digits
	try {
		digits = new BigDecimal(channel.toString().trim()).intValue().toString()
	} catch (err) {
		logWarn("setChannel: ${channel} is not a channel number")
		return
	}
	List keys = []
	digits.each { keys << it.toString() }
	keys << "ENTER"
	state.channelWanted = digits
	state.remove("appWanted")
	queueItems([[keys: keys, delay: 500, done: "channelSent"]])
	logInfo("setting channel ${digits}")
}

def channelSet(channel) { setChannel(channel) }

def channelSent() {
	String chan = state.channelWanted
	if (chan == null) { return }
	state.remove("channelWanted")
	setMedia([chan: chan, channelName: chan, source: "dtv"])
}

//	The channel is not known after a step, and the TV cannot be asked.
def channelStepped() {
	showLive()
}

def showLive() { setMedia([channelName: "Live TV", source: "dtv"]) }

List liveItems(String route) {
	return [[key: route, delay: menuDelayMs()], [key: "ENTER", delay: 1200]]
}

def goLive(String route) {
	List items = liveItems(route)
	items[1].done = "showLive"
	state.remove("appWanted")
	queueItems(items)
}

//	KEY_TV does not return to live TV on 2024/2025 sets. These do.
def liveTv() { goLive("GUIDE") }
def liveTvSource() { goLive("SOURCE") }

def setInputSource(source) {
	String src = source.toString().trim()
	String key = src.toUpperCase().replaceAll("[^A-Z0-9]", "")
	if (key in ["DTV", "TV", "LIVETV", "DIGITALTV"]) {
		goLive(liveTvRoute ?: "GUIDE")
	} else if (key ==~ /HDMI[1-4]?/) {
		state.remove("appWanted")
		state.sourceWanted = key
		queueItems([[key: key, done: "sourceSent"]])
	} else {
		logWarn("setInputSource: ${src} is not one of dtv, HDMI, HDMI1 to HDMI4")
	}
}

def sourceSent() {
	String src = state.sourceWanted
	if (src == null) { return }
	state.remove("sourceWanted")
	setMedia([channelName: src, source: src])
}

def channelUp() { queueItems([[key: "CHUP", done: "channelStepped"]]) }
def channelDown() { queueItems([[key: "CHDOWN", done: "channelStepped"]]) }
def previousChannel() { queueItems([[key: "PRECH", done: "channelStepped"]]) }
def channelList() { sendKey("CH_LIST") }
def sourceSetOSD() { sendKey("SOURCE") }
def sourceToggle() { sendKey("HDMI") }


// =========================================================================
// ===== APPS ==============================================================
// =========================================================================

//	What channelName shows for an app: the end of its id, as the Replica driver had it.
String shownName(String appId) {
	if (appId.contains(".")) { return appId.substring(appId.lastIndexOf(".") + 1) }
	String longId = APP_ALT.find { it.value == appId }?.key
	if (longId) { return shownName(longId) }
	return (state.appData?.find { it.value == appId }?.key ?: appId).toString()
}

def launchApp(app) {
	String appId = app.toString().trim()
	if (APP_IDS[appId.toLowerCase()]) { appId = APP_IDS[appId.toLowerCase()] }
	logInfo("opening ${shownName(appId)}")
	state.remove("channelWanted")
	if (appId == "org.tizen.epg") {
		//	the guide is a key, not an app
		state.remove("appWanted")
		queueItems([[key: "GUIDE", done: "guideShown"]])
		return
	}
	List ids = APP_ALT[appId] ? [APP_ALT[appId], appId] : [appId]
	//	start with the id that worked last time
	String known = state.appWorks ? state.appWorks[appId] : null
	if (known) { ids = [known] + (ids - known) }
	state.appWanted = appId
	postApp(appId, ids, 0)
}

def guideShown() {
	setMedia([channelName: "epg", source: "dtv"])
}

def postApp(String appId, List ids, Integer n) {
	asynchttpPost("launchParse",
		[uri: "http://${deviceIp}:8001/api/v2/applications/${ids[n]}",
		 requestContentType: "application/json", body: "", timeout: 5],
		[appId: appId, ids: ids, n: n])
}

def launchParse(resp, data) {
	if (state.appWanted != data.appId) { return }		// something else was asked for since
	Integer n = data.n as Integer
	if (!resp.hasError() && resp.status == 200) {
		runInMillis(700, "readApp", [data: [appId: data.appId, ids: data.ids, idn: n, n: 1]])
	} else if (n + 1 < data.ids.size()) {
		postApp(data.appId, data.ids, n + 1)
	} else {
		//	last resort: ask over the remote channel
		logDebug("app request answered ${resp.status}, trying the remote channel")
		queueItems([[raw: JsonOutput.toJson([method: "ms.channel.emit",
			params: [event: "ed.apps.launch", to: "host",
					 data: [action_type: "NATIVE_LAUNCH", appId: data.appId]]])]])
		runInMillis(2000, "readApp", [data: [appId: data.appId, ids: [data.appId], idn: 0, n: 1]])
	}
}

def readApp(data) {
	if (state.appWanted != data.appId) { return }
	asynchttpGet("readAppParse",
		[uri: "http://${deviceIp}:8001/api/v2/applications/${data.ids[data.idn as Integer]}", timeout: 4], data)
}

//	true or false when the TV says whether the app is on screen, null when it does not say.
def appVisible(resp) {
	try {
		if (resp.hasError() || resp.status != 200) { return null }
		def info = new JsonSlurper().parseText(resp.data)
		return (info.visible == null) ? null : (info.visible.toString() == "true")
	} catch (err) {
		return null
	}
}

def readAppParse(resp, data) {
	if (state.appWanted != data.appId) { return }
	Integer idn = data.idn as Integer
	Integer n = data.n as Integer
	if (appVisible(resp) == true) {
		String id = data.ids[idn]
		state.remove("appWanted")
		Map works = state.appWorks ?: [:]
		works[data.appId] = id
		state.appWorks = works
		String shown = shownName(data.appId)
		setMedia([appId: id, appName: shown, channelName: shown])
	} else if (n < 7) {
		runInMillis(1000, "readApp", [data: [appId: data.appId, ids: data.ids, idn: idn, n: n + 1]])
	} else if (idn + 1 < data.ids.size()) {
		postApp(data.appId, data.ids, idn + 1)
	} else {
		state.remove("appWanted")
		logWarn("${shownName(data.appId)} did not open. Is it installed on this TV?")
	}
}

//	On each poll: is the app opened from here still on screen?
def checkApp() {
	String appId = device.currentValue("appId")
	if (!appId || appId.trim() == "" || state.appWanted != null) { return }
	asynchttpGet("checkAppParse",
		[uri: "http://${deviceIp}:8001/api/v2/applications/${appId}", timeout: 4], [appId: appId])
}

def checkAppParse(resp, data) {
	if (device.currentValue("appId") == data.appId && appVisible(resp) == false) { clearMedia() }
}

def appOpenByName(appName) {
	String want = appName.toString().trim().toLowerCase()
	String appId = APP_IDS[want] ?:
		state.appData?.find { it.key.toLowerCase() == want }?.value ?:
		state.appData?.find { it.key.toLowerCase().contains(want) }?.value
	if (!want || !appId) {
		logWarn("appOpenByName: ${appName} is not known. Run the app scan in Preferences.")
		return
	}
	launchApp(appId)
}

def appClose() {
	String appId = device.currentValue("appId")
	if (!appId || appId.trim() == "") {
		exit()
		return
	}
	asynchttpDelete("appCloseParse",
		[uri: "http://${deviceIp}:8001/api/v2/applications/${appId}", timeout: 5])
}

def appCloseParse(resp, data) {
	if (resp.hasError() || resp.status != 200) { exit() }
	clearMedia()
}

//	Looks for installed apps, one id at a time.
def updateAppCodes() {
	if (findAppCodes == null || findAppCodes == "off") { return }
	if (findAppCodes == "startOver") { state.appData = [:] }
	device.updateSetting("findAppCodes", [type: "enum", value: "off"])
	logInfo("looking for apps. Leave the TV on.")
	runIn(5, "getAppData", [data: [n: 0]])
}

def getAppData(data) {
	List ids = appIdList()
	Integer n = data.n as Integer
	while (n < ids.size() && state.appData?.any { it.value == ids[n] }) { n++ }
	if (n >= ids.size()) {
		logInfo("app scan finished: ${state.appData?.keySet()}")
		return
	}
	asynchttpGet("parseGetAppData",
		[uri: "http://${deviceIp}:8001/api/v2/applications/${ids[n]}", timeout: 6], [n: n])
}

def parseGetAppData(resp, data) {
	try {
		if (!resp.hasError() && resp.status == 200) {
			def info = new JsonSlurper().parseText(resp.data)
			if (info?.name && info?.id) {
				Map apps = state.appData ?: [:]
				apps[info.name.toString().split(" - | by |: | \\| ")[0]] = info.id.toString()
				state.appData = apps
			}
		}
	} catch (err) { logDebug("app ${data.n} not understood") }
	runInMillis(500, "getAppData", [data: [n: (data.n as Integer) + 1]])
}

List appIdList() {
	return (APP_IDS.values() as List) + (APP_ALT.values() as List) + [
		"com.samsung.tv.store", "com.samsung.tv.gallery", "org.tizen.apple.apple-music",
		"kk8MbItQ0H.VUDU", "vYmY3ACVaa.emby", "kIciSQlYEM.plex", "ckfgqqzvt0.dplus",
		"gzcc4LRFBF.Peacock", "3KA0pm7a7V.TubiTV", "PvWgqxV3Xa.YouTubeTV", "AQKO41xyKP.AmazonAlexa",
		"3201807016597", "3201601007625", "3201710015037", "3201908019041",
		"3201504001965", "3202203026841", "3202103023232", "3202103023185",
		"3202012022468", "3202012022421", "3202011022316", "3202011022131",
		"3202010022098", "3202009021877", "3202008021577", "3202008021462",
		"3202008021439", "3202007021336", "3202004020674", "3202004020626",
		"3202003020365", "3201910019457", "3201910019449", "3201910019420",
		"3201910019378", "3201910019354", "3201909019271", "3201909019175",
		"3201908019022", "3201907018786", "3201907018784", "3201906018693", "3201901017768",
		"3201812017479", "3201810017091", "3201810017074",
		"3201806016432", "3201806016390", "3201806016381", "3201805016367",
		"3201803015944", "3201803015934", "3201803015869", "3201711015226",
		"3201710015016", "3201710014874", "3201710014866",
		"3201707014489", "3201706014250", "3201706012478", "3201704012212",
		"3201704012147", "3201703012079", "3201703012065", "3201703012029",
		"3201702011851", "3201612011418", "3201611011210", "3201611011005",
		"3201611010983", "3201608010385", "3201608010191", "3201607010031",
		"3201606009910", "3201606009798", "3201604009182", "3201603008746",
		"3201603008210", "3201602007865", "3201601007670", "3201601007230",
		"3201512006963", "3201512006785", "3201511006428", "3201510005981",
		"3201506003488", "3201506003486", "3201506003175", "121299000612",
		"121299000101", "121299000089", "111399002220", "111399002034",
		"111399000741", "111299002148", "111299000769",
		"111012010001", "11101200001", "11101000407", "11091000000"]
}


// =========================================================================
// ===== KEYS ==============================================================
// =========================================================================

def sendKey(key, cmd = "Click") { queueItems([[key: key.toString(), cmd: cmd.toString()]]) }

def sendKeyHold(key, holdMs = 1000) {
	Integer hold = Math.max(100, Math.min(5000, new BigDecimal((holdMs ?: 1000).toString()).intValue()))
	queueItems([[key: key.toString(), hold: hold]])
}

def play() { sendKey("PLAY") }
def pause() { sendKey("PAUSE") }
def stop() { sendKey("STOP") }
def fastBack() { sendKeyHold("LEFT", 1000) }
def fastForward() { sendKeyHold("RIGHT", 1000) }
def exit() { sendKey("EXIT") }
def Return() { sendKey("RETURN") }
def arrowLeft() { sendKey("LEFT") }
def arrowRight() { sendKey("RIGHT") }
def arrowUp() { sendKey("UP") }
def arrowDown() { sendKey("DOWN") }
def enter() { sendKey("ENTER") }
def numericKeyPad() { sendKey("MORE") }
def home() { sendKey("HOME") }
def menu() { sendKey("MENU") }
def guide() { sendKey("GUIDE") }

def remoteControl(key, keyState = null) {
	switch (key.toString().toUpperCase()) {
		case "OK": enter(); break
		case "UP": arrowUp(); break
		case "DOWN": arrowDown(); break
		case "LEFT": arrowLeft(); break
		case "RIGHT": arrowRight(); break
		case "BACK": Return(); break
		case "MENU": menu(); break
		case "HOME": home(); break
		case "PLAY": play(); break
		case "PAUSE": pause(); break
		case "STOP": stop(); break
		case "REWIND": fastBack(); break
		case "FASTFORWARD": fastForward(); break
		case "CHANNELUP": channelUp(); break
		case "CHANNELDOWN": channelDown(); break
		case "VOLUMEUP": volumeUp(); break
		case "VOLUMEDOWN": volumeDown(); break
		case "MUTETOGGLE":
			if (device.currentValue("mute") == "muted") { unmute() } else { mute() }
			break
		default: logWarn("remoteControl: ${key} is not a known key")
	}
}


// =========================================================================
// ===== ART / AMBIENT =====================================================
// =========================================================================

def ambientMode() { sendKey("AMBIENT") }

def artMode() {
	if (getDataValue("frameTv") != "true") {
		logInfo("artMode: this is not a Frame TV")
	} else if (state.artModeWs) {
		artRequest([value: "on", request: "set_artmode_status", id: getDataValue("uuid")])
	} else {
		sendKey("POWER")
	}
}

def artRequest(Map request) {
	queueItems([[chan: "frameArt", raw: JsonOutput.toJson([method: "ms.channel.emit",
		params: [data: JsonOutput.toJson(request), to: "host", event: "art_app_request"]])]])
}


// =========================================================================
// ===== PRESETS ===========================================================
// =========================================================================

def presetUpdateNext() {
	sendEvent(name: "presetUpdateNext", value: "true")
	runIn(5, "undoUpdate")
}
def undoUpdate() { sendEvent(name: "presetUpdateNext", value: "false") }

def presetCreate(presetNumber) {
	String appId = (device.currentValue("appId") ?: "").trim()
	String chan = (device.currentValue("tvChannel") ?: "").trim()
	if (appId) {
		presetSave(presetNumber, [type: "application", execute: device.currentValue("appName"), appId: appId])
	} else if (chan) {
		presetCreateTv(presetNumber, chan, device.currentValue("tvChannelName"))
	} else {
		logWarn("presetCreate: open an app or set a channel from here first")
	}
}

def presetCreateTv(presetNumber, tvChannel, tvChannelName = "") {
	presetSave(presetNumber, [type: "tvChannel", execute: tvChannel.toString(), tvChannelName: tvChannelName])
}

def presetSave(presetNumber, Map preset) {
	Map presets = state.presetData ?: [:]
	presets[presetNumber.toString()] = preset
	state.presetData = presets
	logInfo("preset ${presetNumber} saved: ${preset.execute}")
}

def presetExecute(presetNumber) {
	if (device.currentValue("presetUpdateNext") == "true") {
		undoUpdate()
		presetCreate(presetNumber)
		return
	}
	Map preset = state.presetData ? state.presetData[presetNumber.toString()] : null
	if (preset == null) {
		logWarn("preset ${presetNumber} is not set")
	} else if (preset.type == "application") {
		if (preset.appId) { launchApp(preset.appId) } else { appOpenByName(preset.execute) }
	} else {
		setChannel(preset.execute)
	}
}


// =========================================================================
// ===== BUTTONS (same numbers as v2) ======================================
// =========================================================================

def push(pushed) {
	if (pushed == null) { return }
	Integer button = new BigDecimal(pushed.toString()).intValue()
	switch (button) {
		case 2 : mute(); break
		case 3 : numericKeyPad(); break
		case 4 : Return(); break
		case 5 : liveTvSource(); break
		case 6 : artMode(); break
		case 7 : ambientMode(); break
		case 8 : arrowLeft(); break
		case 9 : arrowRight(); break
		case 10: arrowUp(); break
		case 11: arrowDown(); break
		case 12: enter(); break
		case 13: exit(); break
		case 14: home(); break
		case 15: unmute(); break
		case 16: liveTv(); break
		case 17: getVolumeState(); break
		case 18: channelUp(); break
		case 19: channelDown(); break
		case 20: guide(); break
		case 21: volumeUp(); break
		case 22: volumeDown(); break
		case 23: menu(); break
		case 26: channelList(); break
		case 27: play(); break
		case 28: pause(); break
		case 29: stop(); break
		case 34: previousChannel(); break
		case 35: sourceToggle(); break
		case 36: fastBack(); break
		case 37: fastForward(); break
		case 44: case 45: case 46: case 47: pushWithVariable(button); break
		case 50: presetUpdateNext(); break
		case 51: case 52: case 53: case 54: case 55:
		case 56: case 57: case 58: case 59: case 60:
			presetExecute((button - 50).toString()); break
		default: logDebug("push: button ${button} does nothing")
	}
}

//	44 app name, 45 "preset, channel, title", 46 channel, 47 volume. Use setVariable first.
def pushWithVariable(Integer button) {
	String value = (device.currentValue("variable") ?: "").toString().trim()
	if (!value) {
		logWarn("button ${button}: use setVariable first")
		return
	}
	if (button == 44) {
		appOpenByName(value)
	} else if (button == 46) {
		setChannel(value)
	} else if (button == 47) {
		if (value.isNumber()) { setVolume(value) } else { logWarn("button 47: ${value} is not a number") }
	} else {
		List parts = value.split(",").collect { it.trim() }
		if (parts.size() == 3) {
			presetCreateTv(parts[0], parts[1], parts[2])
		} else {
			logWarn("button 45: the format is preset number, channel, title")
		}
	}
	sendEvent(name: "variable", value: " ")
}


// =========================================================================
// ===== HELPERS ===========================================================
// =========================================================================

//	Sends an event only when the value changed.
def setAttr(String name, value, String unit = null) {
	if (device.currentValue(name)?.toString() == value.toString()) { return }
	Map event = [name: name, value: value,
				 descriptionText: "${device.displayName} ${name} is ${value}${unit ?: ''}"]
	if (unit) { event.unit = unit }
	sendEvent(event)
}

def logInfo(msg) { if (infoLog != false) { log.info "${device.displayName}: ${msg}" } }
def logDebug(msg) { if (logEnable) { log.debug "${device.displayName}: ${msg}" } }
def logWarn(msg) { log.warn "${device.displayName}: ${msg}" }

def debugLogOff() {
	device.updateSetting("logEnable", [type: "bool", value: false])
	logInfo("debug logging off")
}
