'use strict'
// Steuerkreuz ohne Mauszeiger: Die Pfeiltasten springen zum nächsten Link, Knopf oder Feld, OK klickt.
// Läuft in jedem Rahmen der Seite. Rahmen übergeben sich die Auswahl gegenseitig per postMessage.

const DIRECTIONS = { ArrowLeft: 'left', ArrowRight: 'right', ArrowUp: 'up', ArrowDown: 'down' }
const CLICKABLE = [
  'a[href]', 'button', 'input:not([type=hidden])', 'select', 'textarea', 'summary', 'video', 'iframe',
  '[contenteditable=""]', '[contenteditable=true]', '[onclick]', '[tabindex]:not([tabindex^="-"])',
  ...['button', 'link', 'menuitem', 'menuitemradio', 'tab', 'option', 'checkbox', 'radio', 'switch', 'slider']
    .map(role => `[role=${role}]`),
].join()
const TEXT = 'textarea, [contenteditable=""], [contenteditable=true], input:not([type=button], [type=submit], '
  + '[type=reset], [type=checkbox], [type=radio], [type=range], [type=file], [type=image], [type=color])'
// Diese Elemente klickt die Engine bei der Eingabetaste selbst, und zwar als echte Nutzereingabe.
const NATIVE = 'a[href], button, summary, input[type=button], input[type=submit], input[type=reset], input[type=image]'
const SEEK_SECONDS = 10

let current = null
/** Letzte Position der Auswahl, falls die Seite das Element inzwischen ersetzt hat. */
let lastRect = null
let editing = false

// ---- Auswählbare Elemente ----

// Cookie-Hinweise und Player stecken oft in einem Shadow DOM, das die normale Suche nicht sieht.
const shadowOf = el => el.openOrClosedShadowRoot || el.shadowRoot
const parentOf = el => el.parentElement || (el.getRootNode().host ?? null)
let roots = []

function queryAll(selector) {
  const found = [...document.querySelectorAll(selector)]
  for (const root of roots) if (root.isConnected) found.push(...root.querySelectorAll(selector))
  return found
}

function within(outer, el) {
  for (let p = el; p; p = parentOf(p)) if (p === outer) return true
  return false
}

function activeElement() {
  let el = document.activeElement
  for (let root; el && (root = shadowOf(el)) && root.activeElement;) el = root.activeElement
  return el
}

function elementAt(x, y) {
  let el = document.elementFromPoint(x, y)
  for (let root; el && (root = shadowOf(el));) {
    const inner = root.elementFromPoint(x, y)
    if (!inner || inner === el) break
    el = inner
  }
  return el
}

/** Elemente, die nur am Handzeiger als klickbar zu erkennen sind. Die Suche ist teuer und läuft in Pausen. */
let extras = []
let dirty = true, scanning = false, lastScan = 0

function scan() {
  scanning = false
  lastScan = performance.now()
  dirty = false
  const found = []
  const trees = [document.body || document.documentElement]
  let n = 0
  for (const tree of trees) {
    const walker = document.createTreeWalker(tree, NodeFilter.SHOW_ELEMENT)
    for (let el = walker.nextNode(); el && n < 6000; n++, el = walker.nextNode()) {
      const root = shadowOf(el)
      if (root) trees.push(root)
      if (getComputedStyle(el).cursor !== 'pointer') continue
      // Der Zeiger vererbt sich. Nur das äußerste Element zählt.
      const parent = parentOf(el)
      if (parent && getComputedStyle(parent).cursor === 'pointer') continue
      if (!el.closest(CLICKABLE) && !el.querySelector(CLICKABLE)) found.push(el)
    }
  }
  extras = found
  roots = trees.slice(1)
}

/** Änderungen im Shadow DOM meldet der Beobachter nicht. */
function stale() {
  return dirty || (roots.length > 0 && performance.now() - lastScan > 1500)
}

function scheduleScan() {
  if (!stale() || scanning || document.hidden) return
  scanning = true
  setTimeout(() => requestIdleCallback(scan, { timeout: 1000 }), Math.max(0, lastScan + 1500 - performance.now()))
}

new MutationObserver(() => {
  dirty = true
  if (current || lastRect) scheduleScan()
}).observe(document, { childList: true, subtree: true })

function rectOf(el) {
  let r = el.getBoundingClientRect()
  // Ein Link um ein Bild hat oft selbst keine Höhe.
  if ((r.width < 2 || r.height < 2) && el.firstElementChild) r = el.firstElementChild.getBoundingClientRect()
  return r
}

function usable(el, r) {
  if (r.width < 4 || r.height < 4 || el.disabled) return false
  if (el.localName === 'iframe' && (r.width < 60 || r.height < 40)) return false
  return el.checkVisibility({ visibilityProperty: true }) && !el.closest('[inert], [aria-hidden=true]')
}

function candidates() {
  const seen = new Set(queryAll(CLICKABLE))
  for (const el of extras) if (el.isConnected) seen.add(el)
  return seen
}

function onScreen(r) {
  return r.right > 1 && r.bottom > 1 && r.left < innerWidth - 1 && r.top < innerHeight - 1
}

/** Liegt das Element sichtbar obenauf und nicht hinter einem Dialog oder abgeschnitten in einer Liste? */
function exposed(el, r) {
  const left = Math.max(r.left, 0), right = Math.min(r.right, innerWidth)
  const top = Math.max(r.top, 0), bottom = Math.min(r.bottom, innerHeight)
  for (const [fx, fy] of [[0.5, 0.5], [0.15, 0.5], [0.85, 0.5], [0.5, 0.15], [0.5, 0.85]]) {
    const hit = elementAt(left + (right - left) * fx, top + (bottom - top) * fy)
    if (hit && (within(el, hit) || hit.contains(el) && hit !== document.body
        && hit !== document.documentElement && hit.closest(CLICKABLE))) return true
  }
  return false
}

function scroller(el, horizontal) {
  for (let p = el && parentOf(el); p && p !== document.body && p !== document.documentElement; p = parentOf(p)) {
    const room = horizontal ? p.scrollWidth - p.clientWidth : p.scrollHeight - p.clientHeight
    if (room < 2) continue
    const style = getComputedStyle(p)
    if (/auto|scroll|hidden/.test(horizontal ? style.overflowX : style.overflowY)) return p
  }
  return null
}

/** Liegt ein Hinweis über der ganzen Seite, dann ist nur er erreichbar. Liefert seine Fläche. */
function cover() {
  const full = document.fullscreenElement
  if (full) return full
  let found = null
  for (const [x, y] of [[0.02, 0.5], [0.98, 0.5], [0.5, 0.97]]) {
    let layer = null
    for (let p = elementAt(innerWidth * x, innerHeight * y); p; p = parentOf(p)) {
      if (p === document.body || p === document.documentElement) break
      const r = p.getBoundingClientRect()
      if (r.width < innerWidth * 0.95 || r.height < innerHeight * 0.95) continue
      if (getComputedStyle(p).position === 'fixed' || p.matches('dialog:modal')) layer = p
    }
    if (!layer || (found && found !== layer)) return null
    found = layer
  }
  return found
}

// ---- Bewegen ----

/** Kleiner ist besser. Negativ: liegt nicht in dieser Richtung. */
function distance(from, to, dir) {
  const horizontal = dir === 'left' || dir === 'right'
  const [fs, fe, ts, te] = horizontal
    ? [from.left, from.right, to.left, to.right] : [from.top, from.bottom, to.top, to.bottom]
  const [fa, fb, ta, tb] = horizontal
    ? [from.top, from.bottom, to.top, to.bottom] : [from.left, from.right, to.left, to.right]
  const forward = dir === 'right' || dir === 'down'
  // Die Mitte muss klar in der Richtung liegen und das Ziel dort weiter reichen.
  const ahead = forward ? (ts + te) - (fs + fe) : (fs + fe) - (ts + te)
  if (ahead <= 4 || (forward ? te <= fe + 1 && ts <= fs + 1 : ts >= fs - 1 && te >= fe - 1)) return -1
  // Das Video hinter seinen eigenen Knöpfen ist nur nach oben oder unten ein Ziel, und nur als letztes.
  const behind = from.height > 0 && to.left <= from.left && to.right >= from.right && to.top <= from.top && to.bottom >= from.bottom
  if (behind && horizontal) return -1
  const gap = Math.max(0, forward ? ts - fe : fs - te)
  const side = Math.max(0, ta - fb, fa - tb)
  // Links und rechts bleiben in der Zeile. Nur nach links geht es auch schräg, dort sitzen oft Seitenmenüs.
  if (horizontal && side > 0 && (dir === 'right' || te > fs)) return -1
  // Beim Wechsel der Zeile zählt, was am nächsten unter der Mitte liegt.
  const offset = Math.abs((ta + tb) - (fa + fb)) / 2
  const inside = side === 0
  return gap + (behind ? 5000 : 0) + (horizontal && side > 0 ? 5000 : 0) + side * 2.5 + (inside ? Math.min(offset, 400) * 0.15 : offset * 0.3 + 60)
}

function origin() {
  if (current && current.isConnected) {
    const r = rectOf(current)
    if (r.width && onScreen(r)) return r
  }
  if (lastRect && onScreen(lastRect)) return lastRect
  return null
}

function edgeRect(dir) {
  const w = innerWidth, h = innerHeight
  return dir === 'up' ? new DOMRect(0, h, w, 0) : dir === 'left' ? new DOMRect(w, 0, 0, h)
    : dir === 'right' ? new DOMRect(0, 0, 0, h) : new DOMRect(0, 0, w, 0)
}

function find(from, dir, layer = cover()) {
  const horizontal = dir === 'left' || dir === 'right'
  const row = horizontal && current && current.isConnected ? scroller(current, true) : null
  const column = !horizontal && current && current.isConnected ? scroller(current, false) : null
  const reach = innerHeight
  const list = []
  for (const el of candidates()) {
    if (el === current || (current && current.contains(el) && current.localName !== 'iframe' && el.closest(NATIVE) === current)) continue
    const r = rectOf(el)
    if (r.bottom < -reach || r.top > innerHeight + reach) continue
    const score = distance(from, r, dir)
    if (score >= 0) list.push([score, el, r])
  }
  list.sort((a, b) => a[0] - b[0])
  // Die teuren Prüfungen nur für die besten Treffer.
  let checked = 0
  for (const [, el, r] of list) {
    if (!usable(el, r)) continue
    if (++checked > 40) break
    if (onScreen(r)) {
      if (exposed(el, r) || (row && within(row, el)) || (column && within(column, el))) return el
    } else if (horizontal ? row && within(row, el)
        : r.right > 0 && r.left < innerWidth && (!layer || within(layer, el) || (column && within(column, el)))) {
      return el
    }
  }
  return null
}

function scrollPage(dir, layer) {
  const horizontal = dir === 'left' || dir === 'right'
  if (horizontal) return false
  const step = (dir === 'down' ? 1 : -1) * innerHeight * 0.6
  for (const el of [scroller(current, false), layer ? null : document.scrollingElement]) {
    if (!el) continue
    const before = el.scrollTop
    el.scrollBy({ top: step, behavior: 'instant' })
    if (Math.abs(el.scrollTop - before) > 1) return true
  }
  return false
}

function move(dir) {
  const layer = cover()
  if (!lastScan || (layer && stale())) scan()
  // Ein Hinweis hat sich über die Auswahl gelegt: dort neu anfangen.
  if (layer && current && current.isConnected && !within(layer, current) && !exposed(current, rectOf(current))) {
    current = lastRect = null
  }
  const from = origin()
  const search = () => from ? find(from, dir, layer) : find(new DOMRect(0, -1, 1, 0), 'down', layer)
  let next = search()
  if (!next && stale()) {
    scan()
    next = search()
  }
  if (next) {
    select(next, dir)
    return true
  }
  if (scrollPage(dir, layer)) {
    // Die Auswahl darf nicht aus dem Bild rutschen.
    if (current && !onScreen(rectOf(current))) {
      current = lastRect = null
      const visible = find(edgeRect(dir), dir)
      if (visible) select(visible, dir)
    }
    draw()
    return true
  }
  if (window !== window.parent) {
    window.parent.postMessage({ tvweb: 'leave', dir }, '*')
    return true
  }
  return false
}

function select(el, dir) {
  const old = current
  current = el
  editing = false
  const r = rectOf(el)
  const margin = innerHeight * 0.12
  if (r.top < margin || r.bottom > innerHeight - margin || r.left < 0 || r.right > innerWidth) {
    el.scrollIntoView({ block: r.height > innerHeight * 0.8 ? 'nearest' : 'center', inline: 'nearest', behavior: 'instant' })
  }
  const active = activeElement()
  if (el.matches(TEXT) || el.localName === 'iframe' || el.localName === 'select') {
    // Ein Textfeld öffnet die Bildschirmtastatur erst mit OK.
    if (active && active !== document.body) active.blur()
  } else {
    el.focus({ preventScroll: true })
    if (activeElement() !== el && active && active !== document.body) active.blur()
  }
  hover(old, el)
  draw()
  if (el.localName === 'iframe' && dir) el.contentWindow.postMessage({ tvweb: 'enter', dir }, '*')
}

function pointer(el, type, extra) {
  const r = rectOf(el)
  const x = Math.min(innerWidth - 1, Math.max(0, r.left + r.width / 2))
  const y = Math.min(innerHeight - 1, Math.max(0, r.top + r.height / 2))
  const Type = type.startsWith('pointer') ? PointerEvent : MouseEvent
  const bubbles = !/enter|leave/.test(type)
  return el.dispatchEvent(new Type(type, {
    bubbles, cancelable: bubbles, composed: true, clientX: x, clientY: y, pointerType: 'mouse', isPrimary: true, pointerId: 1, ...extra,
  }))
}

/** Vorschauen und Menüs, die sonst beim Darüberfahren mit der Maus erscheinen. */
function hover(old, el) {
  if (old && old !== el && old.isConnected) for (const t of ['pointerout', 'mouseout', 'mouseleave']) pointer(old, t)
  for (const t of ['pointerover', 'mouseover', 'mouseenter', 'pointermove', 'mousemove']) pointer(el, t)
}

function click(el) {
  pointer(el, 'pointerdown', { button: 0, buttons: 1 })
  pointer(el, 'mousedown', { button: 0, buttons: 1 })
  pointer(el, 'pointerup', { button: 0 })
  pointer(el, 'mouseup', { button: 0 })
  el.click()
}

// ---- OK-Taste ----

/** Gibt true zurück, wenn die Engine die Taste nicht mehr bekommen soll. */
function activate() {
  const el = current
  if (!el || !el.isConnected) return false
  if (el.matches(TEXT)) {
    editing = true
    el.focus()
    return true
  }
  if (el.localName === 'select') {
    el.focus()
    el.showPicker()
    return true
  }
  if (el.localName === 'iframe') {
    el.focus()
    el.contentWindow.postMessage({ tvweb: 'enter', dir: 'down' }, '*')
    return true
  }
  if (el.localName === 'video') {
    toggle(el)
    return true
  }
  if (el.matches(NATIVE)) {
    if (activeElement() !== el) el.focus({ preventScroll: true })
    if (activeElement() === el) return false
  }
  click(el)
  return true
}

/** Klickt auf das Video. Reagiert der Player nicht, wird es direkt gestartet oder angehalten. */
function toggle(video) {
  const paused = video.paused
  const r = rectOf(video)
  const top = elementAt(r.left + r.width / 2, r.top + r.height / 2)
  click(top && top.localName !== 'iframe' ? top : video)
  setTimeout(() => {
    if (video.isConnected && video.paused === paused) paused ? video.play().catch(() => {}) : video.pause()
  }, 250)
}

function mainVideo() {
  let best = null, size = 0
  for (const v of queryAll('video')) {
    const r = v.getBoundingClientRect()
    if (v.readyState > 0 && r.width * r.height > size) {
      best = v
      size = r.width * r.height
    }
  }
  return best
}

/** Der Player bekommt die Pfeiltaste. Spult er nicht selbst, hilft die App nach. */
function seekFallback(dir) {
  const video = mainVideo()
  if (!video) return
  const before = video.currentTime
  setTimeout(() => {
    if (Math.abs(video.currentTime - before) > 2 || video.seeking || !Number.isFinite(video.duration)) return
    video.currentTime = Math.max(0, Math.min(video.duration - 1, before + (dir === 'right' ? SEEK_SECONDS : -SEEK_SECONDS)))
  }, 200)
}

function mediaKey(dir) {
  const video = mainVideo()
  if (video) {
    const init = { bubbles: true, cancelable: true, composed: true, key: dir === 'right' ? 'ArrowRight' : 'ArrowLeft' }
    const keyCode = dir === 'right' ? 39 : 37
    for (const type of ['keydown', 'keyup']) {
      synthetic = true
      video.dispatchEvent(new KeyboardEvent(type, { ...init, code: init.key, keyCode, which: keyCode }))
      synthetic = false
    }
    seekFallback(dir)
    return
  }
  for (const frame of queryAll('iframe')) {
    frame.contentWindow.postMessage({ tvweb: 'seek', dir }, '*')
  }
}

// ---- Tasten ----

let synthetic = false
/** Im Vollbild gehören links und rechts dem Player, bis hoch oder runter seine Knöpfe auswählt. */
let controlsUntil = 0
/** Unterdrückte Tasten: Auch ihr Loslassen darf die Seite nicht sehen. */
const swallowed = new Set()

function swallow(e) {
  e.preventDefault()
  e.stopImmediatePropagation()
  swallowed.add(e.key)
}

addEventListener('keydown', e => {
  if (synthetic || !e.isTrusted || e.ctrlKey || e.altKey || e.metaKey || e.isComposing) return
  const dir = DIRECTIONS[e.key]
  if (e.key === 'MediaFastForward' || e.key === 'MediaRewind') {
    swallow(e)
    mediaKey(e.key === 'MediaFastForward' ? 'right' : 'left')
    return
  }
  if (!dir && e.key !== 'Enter') return
  scheduleScan()

  const active = activeElement()
  if (editing && (!active || active !== current)) editing = false
  if (editing) {
    // Im Textfeld: links und rechts bewegen die Schreibmarke, hoch und runter verlassen es.
    if (!dir || dir === 'left' || dir === 'right') return
    editing = false
  }

  const full = document.fullscreenElement
  if (full) {
    const now = performance.now()
    const controls = now < controlsUntil
    if (full.localName === 'iframe') {
      swallow(e)
      full.focus()
      return
    }
    if (!controls && (dir === 'left' || dir === 'right')) {
      seekFallback(dir)
      return
    }
    if (!controls && !dir) {
      const video = mainVideo()
      if (video) {
        swallow(e)
        if (!e.repeat) toggle(video)
        return
      }
    }
    controlsUntil = now + 5000
    setTimeout(draw, 5100)
    const video = mainVideo()
    if (video && !controls) {
      // Der Player blendet seine Knöpfe ein. Der erste ist der unten in der Mitte.
      pointer(video, 'pointermove')
      pointer(video, 'mousemove')
      current = null
      const first = find(new DOMRect(innerWidth / 2 - 1, innerHeight - 1, 2, 1), 'up')
      if (first && first !== video) {
        swallow(e)
        select(first)
        return
      }
    }
  }

  if (dir) {
    swallow(e)
    move(dir)
  } else if (e.repeat) {
    swallow(e)
  } else if (activate()) {
    swallow(e)
  }
}, true)

addEventListener('keyup', e => {
  if (!synthetic && e.isTrusted && swallowed.delete(e.key)) {
    e.preventDefault()
    e.stopImmediatePropagation()
  }
}, true)
addEventListener('keypress', e => {
  if (e.isTrusted && swallowed.has(e.key)) {
    e.preventDefault()
    e.stopImmediatePropagation()
  }
}, true)

// ---- Rahmen ----

addEventListener('message', e => {
  const message = e.data
  if (!message || typeof message !== 'object' || typeof message.tvweb !== 'string') return
  const dir = Object.values(DIRECTIONS).find(d => d === message.dir)
  const frame = queryAll('iframe').find(f => f.contentWindow === e.source)
  const parent = e.source === window.parent && window !== window.parent
  if (!dir || (!frame && !parent)) return
  e.stopImmediatePropagation()
  if (message.tvweb === 'enter' && parent) {
    current = lastRect = null
    scan()
    const target = find(edgeRect(dir), dir)
    if (!target) return // Der Rahmen bleibt als Ganzes ausgewählt, die Pfeiltasten gehen daran vorbei.
    select(target)
    window.parent.postMessage({ tvweb: 'entered', dir }, '*')
  } else if (message.tvweb === 'entered' && frame && frame === current) {
    frame.focus()
    hide()
  } else if (message.tvweb === 'leave' && frame && activeElement() === frame) {
    current = frame
    // Geht es dort nicht weiter, bleibt die Auswahl im Rahmen.
    if (move(dir) && current !== frame) {
      if (activeElement() === frame) frame.blur()
      window.focus()
      draw()
    }
  } else if (message.tvweb === 'seek' && parent) {
    mediaKey(dir)
  }
}, true)

// ---- Rahmen um die Auswahl ----

let ring = null, frameRequest = 0, drawUntil = 0

function hide() {
  if (ring) ring.style.setProperty('display', 'none', 'important')
}

function draw() {
  drawUntil = performance.now() + 700
  if (!frameRequest) follow()
}

/** Folgt der Auswahl noch kurz, weil Seiten beim Auswählen gern vergrößern oder verschieben. */
function follow() {
  frameRequest = 0
  const active = activeElement()
  const focused = document.hasFocus() && !(active && active.localName === 'iframe')
  const hidden = document.fullscreenElement && performance.now() >= controlsUntil
  if (!current || !current.isConnected || !focused || hidden) {
    hide()
  } else {
    const r = rectOf(current)
    lastRect = r
    if (!ring) {
      ring = document.createElement('div')
      ring.setAttribute('popover', 'manual')
      ring.setAttribute('aria-hidden', 'true')
    }
    if (!ring.isConnected) document.documentElement.append(ring)
    const style = {
      all: 'initial', display: 'block', position: 'fixed', inset: 'auto', margin: '0', padding: '0',
      left: `${r.left - 5}px`, top: `${r.top - 5}px`, width: `${r.width + 10}px`, height: `${r.height + 10}px`,
      'box-sizing': 'border-box', border: '4px solid #5cc6a7', 'border-radius': '8px', background: 'transparent',
      'box-shadow': '0 0 0 2px rgba(0,0,0,.7), inset 0 0 0 2px rgba(0,0,0,.5)',
      'pointer-events': 'none', 'z-index': '2147483647',
    }
    for (const [name, value] of Object.entries(style)) ring.style.setProperty(name, value, 'important')
    raise()
  }
  if (performance.now() < drawUntil) frameRequest = requestAnimationFrame(follow)
}

/** Über Dialogen und Vollbild bleiben: Dort zählt, was zuletzt geöffnet wurde. */
let raisedOver = null
function raise() {
  const top = document.fullscreenElement || [...document.querySelectorAll('dialog:modal')].pop() || document
  if (ring.matches(':popover-open')) {
    if (raisedOver === top) return
    ring.hidePopover()
  }
  raisedOver = top
  ring.showPopover()
}

addEventListener('scroll', () => { if (current) draw() }, { capture: true, passive: true })
addEventListener('resize', () => { if (current) draw() })
addEventListener('focus', () => { if (current) draw() })
addEventListener('blur', hide)
document.addEventListener('fullscreenchange', () => {
  controlsUntil = 0
  draw()
})
