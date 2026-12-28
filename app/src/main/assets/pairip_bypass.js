'use strict';
// PairIP Frida bypass - based on "Bypassing Pairip VM Protection on Android"
// (Farman Ullah Marwat, Medium). Attach AFTER the app has fully loaded (attach, never spawn):
//   frida -H 127.0.0.1:27043 -F <package> -l pairip_bypass.js
// PairIP's init runs in CoreComponentFactory.<clinit> (before attachBaseContext) so spawning
// gets detected at once.

var libc = Process.findModuleByName('libc.so');

// ---- 1. block the termination paths (tgkill SIGRTMIN+2, kill, raise) ----
['kill', 'tgkill', 'raise'].forEach(function (name) {
    var fn = libc ? libc.findExportByName(name) : null;
    if (!fn) return;
    Interceptor.attach(fn, {
        onEnter: function (args) {
            if (name === 'tgkill') { if (args[2].toInt32() !== 0) args[2] = ptr(0); }
            else if (name === 'kill') { if (args[0].toInt32() === Process.id) args[1] = ptr(0); }
            else { args[0] = ptr(0); }
        },
        onLeave: function (retval) { retval.replace(ptr(0)); }
    });
});
console.log('[*] termination blocked');

// ---- 2. sanitized /proc copies (frida/gum lines removed) ----
var FAKE_DIR = '/data/local/tmp/';
function sanitize(name) {
    try {
        var txt = File.readAllText('/proc/self/' + name);
        var lines = txt.split('\n').filter(function (l) {
            return !/frida|gadget|gum|linjector|re.frida/i.test(l);
        });
        var dst = FAKE_DIR + 'pp_' + name;
        File.writeAllText(dst, lines.join('\n'));
        return dst;
    } catch (e) {
        return null;
    }
}

// ---- 3. hook PairIP's own SVC #0 syscall wrapper ----
var mod = Process.findModuleByName('libpairipcore.so');
var svcOffset = -1;
if (mod) {
    for (var i = 0; i < mod.size - 4; i += 4) {
        try {
            if (mod.base.add(i).readU32() === 0xD4000001) { svcOffset = i; break; }
        } catch (e) { break; }
    }
}
if (svcOffset >= 0) {
    console.log('[*] SVC #0 at 0x' + svcOffset.toString(16));
    var wrapper = mod.base.add(svcOffset - 0x1c);
    Interceptor.attach(wrapper, {
        onEnter: function (args) {
            var nr = args[0].toInt32();
            if (nr === 0x38) { // openat
                try {
                    var path = args[2].readUtf8String();
                    if (path === '/proc/self/maps' || path === '/proc/self/status'
                            || path.indexOf('/proc/self/fd') === 0) {
                        var fake = sanitize(path.split('/').pop());
                        if (fake) args[2] = Memory.allocUtf8String(fake);
                    }
                } catch (e) { }
            }
        }
    });
    setInterval(function () { sanitize('maps'); sanitize('status'); }, 3000);
} else {
    console.log('[-] libpairipcore.so not loaded (start the app first)');
}

// ---- 4. exception handler: patch crash points discovered at runtime ----
try {
    Process.setExceptionHandler(function (details) {
        try {
            if (details.type === 'access-violation' || details.type === 'illegal-instruction') {
                console.log('[!] crash at ' + details.address + ' - patching');
                Memory.patchCode(details.address, 4, function (code) {
                    code.writeU32(0xD503201F); // nop
                });
                return true;
            }
        } catch (e) { }
        return false;
    });
} catch (e) { }

console.log('[+] pairip bypass installed');
