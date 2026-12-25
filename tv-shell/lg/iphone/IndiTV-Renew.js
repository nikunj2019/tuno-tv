// Variables used by Scriptable.
// icon-color: teal; icon-glyph: tv;
// Run inside Scriptable once, then schedule with Shortcuts. Never put
// the LG link in the script, shortcut parameter, logs or a shared file.
// This community workflow needs an active LG Developer Mode session.

const KEY = 'com.inditv.player.lg.devmode.v1'
const BASE = 'https://developer.lge.com/secure/'
const RESET = BASE + 'ResetDevModeSession.dev?sessionToken='
const CHECK = BASE + 'CheckDevModeSession.dev?sessionToken='
const FALLBACK = 'On the TV, check Developer Mode → Remain Session and press EXTEND before zero.'
const manual = config.runsInApp && !config.runsWithSiri && args.shortcutParameter !== 'weekly'

function valid(token) {
  return typeof token === 'string' && /^[a-zA-Z0-9]{1,512}$/.test(token)
}

async function request(endpoint, token) {
  // Rebuild the address using constants. Never open a pasted URL verbatim.
  if (!valid(token) || (endpoint !== CHECK && endpoint !== RESET)) return null
  try {
    const address = endpoint + token
    const req = new Request(address)
    req.method = 'GET'
    req.headers = {Accept: 'application/json', 'Cache-Control': 'no-cache, no-store'}
    req.timeoutInterval = 8
    req.allowInsecureRequest = false
    let redirected = false
    req.onRedirect = () => { redirected = true; return null }
    const body = await req.loadString()
    const res = req.response
    if (redirected || !res || res.url !== address || res.statusCode !== 200 ||
        typeof body !== 'string' || body.length > 16384) return null
    const result = JSON.parse(body)
    return result && result.result === 'success' ? result : null
  } catch (_) {
    // Exceptions from the network client can contain the complete URL.
    return null
  }
}

async function renew() {
  const saved = Keychain.contains(KEY)
  let setup = !saved
  if (manual && saved) {
    const menu = new Alert()
    menu.title = 'LG Developer Mode'
    menu.addAction('Renew now')
    menu.addAction('Replace link')
    menu.addDestructiveAction('Forget link')
    menu.addCancelAction('Cancel')
    const action = await menu.presentAlert()
    if (action === -1) return null
    if (action === 2) {
      Keychain.remove(KEY)
      return 'Link removed. Turn off the weekly automation in Shortcuts.'
    }
    setup = action === 1
  }
  let token
  if (setup) {
    if (!manual) return 'Run IndiTV-Renew in Scriptable to set up a renewal link. ' + FALLBACK
    const form = new Alert()
    form.title = 'LG renewal link'
    form.message = 'Paste the private link from webOS Dev Manager → Info → Renew automatically. Only LG receives the token. Scriptable stores it in Keychain once accepted.'
    form.addSecureTextField('Private LG renewal URL', '')
    form.addAction('Save & renew')
    form.addCancelAction('Cancel')
    if ((await form.presentAlert()) !== 0) return null
    const input = form.textFieldValue(0).trim()
    token = input.startsWith(RESET) ? input.slice(RESET.length) : ''
    if (!valid(token)) return 'Invalid link. Copy the complete HTTPS renewal link from webOS Dev Manager. No changes were saved.'
  } else {
    token = Keychain.get(KEY)
  }
  if (!(await request(RESET, token))) {
    return 'LG renewal unconfirmed. Check internet access and retry. If needed, replace the link in Scriptable. ' + FALLBACK
  }
  if (setup) Keychain.set(KEY, token)
  const status = await request(CHECK, token)
  const time = status && typeof status.errorMsg === 'string' &&
    /^(\d{1,4}):([0-5]?\d):([0-5]?\d)$/.exec(status.errorMsg)
  if (!time || Number(time[1]) > 1000) {
    return 'LG accepted the request, but the timer could not be verified. ' + FALLBACK
  }
  const hours = Number(time[1])
  const minutes = Number(time[2])
  if (hours < 192) {
    return 'LG reports only ' + hours + 'h ' + minutes + 'm left. A weekly schedule may miss expiry. ' + FALLBACK
  }
  return 'LG accepted the request and reports ' + hours + 'h ' + minutes + 'm remaining.'
}

async function report(message) {
  if (!message) return
  if (!manual) Script.setShortcutOutput(message)
  if (manual) {
    const alert = new Alert()
    alert.title = 'Indi TV · LG Developer Mode'
    alert.message = message
    alert.addAction('OK')
    await alert.presentAlert()
    return
  }
  const notice = new Notification()
  notice.title = 'Indi TV · LG Developer Mode'
  notice.body = message
  await notice.schedule()
}

let result
try {
  result = await renew()
} catch (_) {
  result = 'Could not complete setup or renewal. Unlock the phone and run IndiTV-Renew in Scriptable. ' + FALLBACK
}
try {
  await report(result)
} catch (_) {
  // A denied notification leaves the non-sensitive Shortcuts output intact.
}
Script.complete()
