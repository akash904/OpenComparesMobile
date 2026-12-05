/*
 * Open Compares cart actions.
 *
 * Runs inside a marketplace page that lists a product, finds that product's card by name and
 * price, and reads or presses its ADD button or quantity stepper. One action per run: the app
 * waits between runs so the site can update. It never goes near checkout or payment.
 *
 * Called with {mode: "find" | "add" | "plus" | "minus" | "variant" | "confirm" | "lines" | "items" | "removeOne" |
 * "page" | "pageAdd" | "open", name, price, force}.
 * "open" taps the card's name to show the product, for sites that show it over the search.
 * "items" reads each cart line's name, count, price, pack size and link: {lines: [...], units}.
 * force presses even when the card doesn't look live yet, after the app has waited long enough.
 * "lines" and "removeOne" work on a cart page without a name: they count every line's items,
 * or take one item out of the first line, returning {lines, units, pressed}.
 * "variant" and "confirm" work in a pack-size picker some sites open after ADD (Instamart):
 * the first adds the row with the right price, the second closes the picker with Confirm. An empty price matches
 * any price, for cart pages that show line totals.
 * Returns: JSON string {found, live, count, canAdd, canPlus, outOfStock, cardText}; live is false
 * while the card's buttons don't work or its count can't be trusted yet, and then nothing is pressed.
 */
(function (args) {
  var ADD_RE = /^(?:add|add to cart|add to bag|\+ ?add|add ?\+)$/i;
  var OOS_RE = /out of stock|sold out|notify me|currently unavailable/i;

  function norm(s) {
    return (s || "").replace(/ /g, " ").replace(/\s+/g, " ").trim().toLowerCase();
  }

  // "Potato (Aloo)" on a search page can be just "Potato" in the cart.
  function stripped(s) {
    return norm(s).replace(/\s*\([^)]*\)/g, "").trim();
  }

  function compact(s) {
    return (s || "").replace(/[\s,]/g, "").toLowerCase();
  }

  // The control to press for an element. Never a link: whole product cards are often links,
  // and following one opens the product page instead of adding it.
  function clickable(el) {
    return (el.closest && el.closest("button, [role=button]")) || el;
  }

  // Presses a control. A control inside a card that is a link (Flipkart) would also follow the
  // link and open the product page, so the link is told to stay put for this one click.
  function press(el) {
    var link = el.closest && el.closest("a[href]");
    function stay(e) { e.preventDefault(); }
    // A plain box, not a button (Flipkart's "Add" on items with options), may only take a press
    // that starts with the finger going down; a click alone reaches the card and opens it.
    if (!el.closest("button, [role=button]")) {
      var r = el.getBoundingClientRect();
      var at = { bubbles: true, cancelable: true, composed: true, clientX: r.left + r.width / 2, clientY: r.top + r.height / 2,
        pointerId: 1, pointerType: "touch", isPrimary: true, button: 0, buttons: 1 };
      el.dispatchEvent(new PointerEvent("pointerdown", at));
      at.buttons = 0;
      el.dispatchEvent(new PointerEvent("pointerup", at));
      // Then the mouse events a real tap sends before its click: Flipkart's desktop pages
      // (React Native for Web) start a press on mousedown and ignore the rest without it.
      var mouse = { bubbles: true, cancelable: true, composed: true, clientX: at.clientX, clientY: at.clientY, button: 0, buttons: 1, view: window };
      el.dispatchEvent(new MouseEvent("mousedown", mouse));
      mouse.buttons = 0;
      el.dispatchEvent(new MouseEvent("mouseup", mouse));
    }
    if (link) link.addEventListener("click", stay);
    try {
      el.click();
    } finally {
      if (link) link.removeEventListener("click", stay);
    }
  }

  // React sites (Flipkart) draw their cards a second or two before the buttons work, and a press
  // in between falls through to the card's link. A control is live once the page has finished
  // loading and, on a React page, React has attached to it or a box around it.
  function hasReactKey(el, prefix) {
    for (var k in el) if (k.indexOf(prefix) === 0) return true;
    return false;
  }
  function live(el) {
    if (!el || args.force) return true;
    var tops = document.querySelectorAll("body, body > *, body > * > *");
    var react = false;
    for (var i = 0; i < tops.length && !react; i++) react = hasReactKey(tops[i], "__react");
    // A page drawn by its server (Amazon's) works as soon as it is parsed; it may never say
    // "complete" while it keeps loading more below. So does a plain form's button, even on a
    // page with some React in it (Amazon's search page).
    if (!react || (el.closest && el.closest("form"))) return document.readyState !== "loading";
    if (document.readyState !== "complete") return false;
    for (var e = el; e && e !== document.body; e = e.parentElement) {
      if (hasReactKey(e, "__reactProps")) return true;
    }
    return false;
  }

  // Flipkart draws its search list, then draws it again several seconds after loading, and only
  // the second list shows what is already in the cart: until then a card in the cart can still
  // say ADD, and the new cards fill in their counts a moment after they appear. There a card is
  // trusted only a few seconds after that redraw has been seen (a card marked after loading has
  // been replaced), or long enough after loading that it has surely passed.
  var REDRAWS_LIST = /(^|\.)flipkart\.com$/.test(location.hostname) && /^\/search/.test(location.pathname);
  var REDRAW_MS = 15000;
  var AFTER_REDRAW_MS = 3000;
  function settled() {
    if (!REDRAWS_LIST) return true;
    if (window.__ocRedrawnAt) return Date.now() - window.__ocRedrawnAt > AFTER_REDRAW_MS;
    var loaded = performance.timing.loadEventEnd;
    return loaded > 0 && Date.now() - loaded > REDRAW_MS;
  }

  function visibleText(el) {
    return el.getBoundingClientRect().width > 0 ? (el.innerText || "").trim() : "";
  }

  // True for an Amazon.in card whose add-to-cart form fills the Amazon Now cart (local market,
  // "Fresh" client) rather than the normal one. On Amazon Now's own pages that is the right cart.
  function nowOnlyAdd(card) {
    var forms = card.querySelectorAll("form");
    for (var i = 0; i < forms.length; i++) if (nowForm(forms[i])) return true;
    return false;
  }

  // An Amazon.in add button for the Amazon Now cart: Amazon names it "freshAddToCart…", or it
  // sits in an Amazon Now form. Never on Amazon Now's own pages.
  function nowButton(el) {
    if (!el || !/(^|\.)amazon\.in$/.test(location.hostname) || /^\/tez\//.test(location.pathname)) return false;
    for (var e = el, up = 0; e && e !== document.body && up < 6; e = e.parentElement, up++) {
      if (/^fresh/i.test(e.id || "")) return true;
    }
    return !!el.closest && nowForm(el.closest("form"));
  }

  // An Amazon.in form that adds to the Amazon Now cart: it posts to the local market, or its
  // client is a "Fresh" one. Never on Amazon Now's own pages, where that is the cart wanted.
  function nowForm(f) {
    if (!f || !/(^|\.)amazon\.in$/.test(location.hostname) || /^\/tez\//.test(location.pathname)) return false;
    var client = f.querySelector("input[name=clientName]");
    return /\/local-market\//.test(f.getAttribute("action") || "") || !!(client && /fresh/i.test(client.value || ""));
  }

  // ADD button inside a card, or null. Real buttons first; otherwise the innermost element
  // reading "ADD", so a wrapper around the whole card is never chosen.
  function addButton(card) {
    var buttons = card.querySelectorAll("button, [role=button]");
    for (var i = 0; i < buttons.length; i++) {
      var t = visibleText(buttons[i]);
      if (t.length <= 14 && ADD_RE.test(t)) return buttons[i];
    }
    var all = card.querySelectorAll("div, span");
    for (var j = all.length - 1; j >= 0; j--) {
      var u = visibleText(all[j]);
      if (u.length <= 14 && ADD_RE.test(u) && !all[j].querySelector("div, span")) return clickable(all[j]);
    }
    // Icon-only add buttons, e.g. Instamart's "+" labelled "Add item to cart".
    var labelled = card.querySelectorAll("[aria-label], [data-testid]");
    for (var k = 0; k < labelled.length; k++) {
      var aria = labelled[k].getAttribute("aria-label") || "";
      var testid = labelled[k].getAttribute("data-testid") || "";
      var isAdd = /^add(\s|$)/i.test(aria) || /(^|[-_])add($|[-_]to[-_]cart)|add-to-cart/i.test(testid);
      if (isAdd && labelled[k].getBoundingClientRect().width > 0) return clickable(labelled[k]);
    }
    return null;
  }

  function isButton(el) {
    return el && (el.tagName === "BUTTON" || el.getAttribute("role") === "button");
  }

  // A small control next to the count: an icon, "+" or "-", not a block of text.
  function smallControl(el) {
    if (!el || el.nodeType !== 1) return false;
    var t = (el.innerText || el.textContent || "").trim();
    return t.length <= 2 && el.getBoundingClientRect().width > 0;
  }

  function siblingElement(node, forward) {
    for (var n = forward ? node.nextSibling : node.previousSibling; n; n = forward ? n.nextSibling : n.previousSibling) {
      if (n.nodeType === 1) return n;
      if (n.nodeType === 3 && n.textContent.trim()) return null;
    }
    return null;
  }

  // The quantity stepper: [minus] count [plus]. Returns {count, plus, minus} or null.
  // Sites lay it out as buttons around a count element, or as icons around a bare number.
  function stepper(card) {
    var inc = card.querySelector('[aria-label*="increase" i], [aria-label*="increment" i]');
    var dec = card.querySelector('[aria-label*="decrease" i], [aria-label*="decrement" i], [aria-label*="remove" i]');
    // Amazon: "Increase quantity by one" with a count that reads "1 in cart" (search page) or
    // is in the button's own label, "..., Quantity is 1" (cart page). At 1 the other side says
    // "Minimum quantity is 1" or is "Delete <product>", which takes out the whole line, so
    // it only counts as − then.
    if (inc) {
      var labelled = /quantity is (\d{1,2})\b/i.exec(inc.getAttribute("aria-label") || "");
      for (var b1 = inc.parentElement, d1 = 0; b1 && d1 < 4; b1 = b1.parentElement, d1++) {
        var inCart = /(?:^|\n)\s*(\d{1,2}) in cart\s*(?:\n|$)/i.exec(b1.innerText || "") || labelled;
        if (!inCart) continue;
        var n1 = parseInt(inCart[1], 10);
        var del = card.querySelector('[aria-label^="delete" i]') || b1.querySelector('[aria-label^="delete" i]');
        var less = dec || (n1 === 1 ? b1.querySelector('[aria-label*="minimum quantity" i], [aria-label^="delete" i]') : null);
        // Above 1 with no − (a seller's minimum quantity), only Delete takes it out: the whole line.
        return { count: n1, plus: clickable(inc), minus: less ? clickable(less) : null, del: del ? clickable(del) : null };
      }
    }
    // Labelled icon pairs with the count drawn elsewhere between them (Instamart): a "remove"
    // control and an "add" control under one parent, and a number in that parent.
    var minusish = card.querySelector('[aria-label*="decre" i], [data-testid*="remove" i], [data-testid*="minus" i], [data-testid*="decrement" i]');
    if (minusish && minusish.getBoundingClientRect().width > 0) {
      var plusish = inc || card.querySelector('[data-testid*="add" i], [aria-label^="add" i], [data-testid*="increment" i], [data-testid*="plus" i]');
      if (plusish) {
        for (var box0 = minusish.parentElement, d0 = 0; box0 && d0 < 4; box0 = box0.parentElement, d0++) {
          if (!box0.contains(plusish)) continue;
          // A count that says itself in words, e.g. Instamart's "Current item count is 1": its
          // rolling digits keep the next number on the page too.
          var said = box0.querySelectorAll('[aria-label*="count" i], [aria-label*="quantity" i]');
          for (var q = 0; q < said.length; q++) {
            var qm = /\b(\d{1,2})\b/.exec(said[q].getAttribute("aria-label"));
            if (qm && said[q] !== minusish && said[q] !== plusish && qm[1] !== "0") {
              return { count: parseInt(qm[1], 10), plus: clickable(plusish), minus: clickable(minusish) };
            }
          }
          var tw = document.createTreeWalker(box0, NodeFilter.SHOW_TEXT);
          while (tw.nextNode()) {
            var n0 = tw.currentNode.textContent.trim();
            var p0 = tw.currentNode.parentElement;
            if (/^\d{1,2}$/.test(n0) && n0 !== "0" && p0 && p0.getBoundingClientRect().width > 0) {
              return { count: parseInt(n0, 10), plus: clickable(plusish), minus: clickable(minusish) };
            }
          }
          break;
        }
      }
    }
    // Flipkart's main cart: no − or +, but a "Qty: 1" picker and a "Remove" link on each line.
    // Remove takes the whole line out, the same as − at 1. Only in a box that holds one line.
    var picker = qtyLine(card);
    if (picker) return picker;
    var walker = document.createTreeWalker(card, NodeFilter.SHOW_TEXT);
    while (walker.nextNode()) {
      var node = walker.currentNode;
      var t = node.textContent.trim();
      var el = node.parentElement;
      // Zepto keeps a hidden "0" stepper behind its ADD button; only a visible count is real.
      if (!/^\d{1,2}$/.test(t) || t === "0" || !el || el.getBoundingClientRect().width === 0) continue;
      // Icons on either side of the number, or of a wrapper around it (Blinkit's cart page,
      // Flipkart, whose number sits three wrappers deep): [icon] 1 [icon].
      for (var at = node, lvl = 0; at && lvl < 4; at = lvl === 0 ? el : at.parentElement, lvl++) {
        var before = siblingElement(at, false);
        var after = siblingElement(at, true);
        if (smallControl(before) && smallControl(after)) {
          // − is the one on the left as drawn: Flipkart puts + first in the page and flips the row.
          var flipped = before.getBoundingClientRect().left > after.getBoundingClientRect().left;
          return {
            count: parseInt(t, 10),
            plus: inc ? clickable(inc) : (flipped ? before : after),
            minus: dec ? clickable(dec) : (flipped ? after : before)
          };
        }
      }
      // A count element between two buttons, possibly inside wrappers.
      var box = el.parentElement;
      for (var d = 0; d < 3 && box; d++, box = box.parentElement) {
        var buttons = Array.prototype.slice.call(box.children).filter(isButton);
        if (buttons.length >= 2) {
          return {
            count: parseInt(t, 10),
            plus: inc ? clickable(inc) : buttons[buttons.length - 1],
            minus: dec ? clickable(dec) : buttons[0]
          };
        }
      }
    }
    return null;
  }

  // Visible text-only elements inside box whose text matches re.
  function leavesMatching(box, re) {
    var all = box.querySelectorAll("div, span, a, button");
    var out = [];
    for (var i = 0; i < all.length; i++) {
      var e = all[i];
      if (e.firstElementChild || e.getBoundingClientRect().width === 0) continue;
      if (re.test((e.textContent || "").trim())) out.push(e);
    }
    return out;
  }

  // A cart line drawn as "Qty: N" with a "Remove" link (Flipkart's main cart), when box holds
  // exactly one such line: {count, plus: null, minus: the Remove link}. Otherwise null.
  function qtyLine(box) {
    var qty = leavesMatching(box, /^qty:?\s*\d{1,2}$/i);
    if (qty.length !== 1) return null;
    var remove = leavesMatching(box, /^remove$/i);
    if (remove.length !== 1 || remove[0].closest("[role=dialog], [role=alertdialog], dialog")) return null;
    return { count: parseInt(/(\d{1,2})$/.exec(qty[0].textContent.trim())[1], 10), plus: null, minus: clickable(remove[0]) };
  }

  // Distinct add or increase controls inside an element: one per product card.
  function controlCount(el) {
    var seen = [];
    var all = el.querySelectorAll("button, [role=button], [aria-label], [data-testid]");
    for (var i = 0; i < all.length; i++) {
      var x = all[i];
      var t = visibleText(x);
      var aria = x.getAttribute("aria-label") || "";
      var tid = x.getAttribute("data-testid") || "";
      var isControl = (t.length <= 14 && ADD_RE.test(t)) || /^add(\s|$)|increase|increment/i.test(aria) ||
        /(^|[-_])add($|[-_]to[-_]cart)|add-to-cart/i.test(tid);
      if (isControl && seen.indexOf(clickable(x)) < 0) seen.push(clickable(x));
    }
    return seen.length;
  }

  // An element with two or more children that each have their own ADD button or stepper is a
  // list of products, never one product's card; climbing past it would borrow a neighbour's
  // button. (A card's own price block and ADD button are separate children, so prices alone
  // can't tell a card from a list.)
  function isList(el) {
    var n = 0;
    for (var c = el.firstElementChild; c; c = c.nextElementSibling) {
      if (hasControl(c)) n++;
      if (n >= 2) return true;
    }
    return false;
  }

  function hasControl(el) {
    return !!(addButton(el) || stepper(el));
  }

  // Cards whose name matches: the nearest ancestor of the name that has an ADD button or stepper.
  function findCards() {
    var want = norm(args.name);
    var wantShort = stripped(args.name);
    // Without a price (cart pages), a name that differs only by a bracketed part also counts.
    var loose = !args.price;
    var cards = [];
    var looked = new Set();
    // innerText lays the page out, which on a big page (Amazon's cart, with its long saved-for-
    // later list) takes seconds over every bit of text: textContent, which costs nothing, rules
    // out the text too short or the boxes too big to be this name first.
    var shortest = Math.min(12, want.length) - 4;
    var longest = want.length * 4 + 200;
    var walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
    while (walker.nextNode()) {
      var el = walker.currentNode.parentElement;
      if (!el || looked.has(el)) continue;
      looked.add(el);
      var raw = el.textContent || "";
      if (raw.length > longest || norm(raw).length < shortest) continue;
      var text = el.innerText || raw;
      var line = norm(text);
      // The name can be a brand line followed by this one ("boAt" + "Airdopes 141 ...").
      var withBrand = line.length >= 12 && want.length > line.length && want.slice(-line.length - 1) === " " + line;
      if (line !== want && !withBrand && !(loose && wantShort && stripped(text) === wantShort)) continue;
      for (var a = el.parentElement, depth = 0; a && a !== document.body && depth < 10; a = a.parentElement, depth++) {
        if (isList(a)) break;
        if (hasControl(a)) {
          if (cards.indexOf(a) < 0) cards.push(a);
          break;
        }
      }
    }
    return cards;
  }

  // Several cards can share a name (sizes, variants): the price tells them apart. Match the
  // number on its own, since some sites (Instamart) draw the rupee sign with CSS.
  var amount = (args.price || "").replace(/[^\d.]/g, "").replace(/\.0+$/, "");
  var priceRe = amount ? new RegExp("(^|[^\\d.])" + amount.replace(".", "\\.") + "(?![\\d])") : null;
  // A pack-size picker opened over the page, if any.
  function openPicker() {
    var dialogs = document.querySelectorAll("[role=dialog], dialog");
    for (var d = dialogs.length - 1; d >= 0; d--) {
      if (dialogs[d].getBoundingClientRect().height > 0 && hasControl(dialogs[d])) return dialogs[d];
    }
    // Flipkart's options sheet is a plain full-screen overlay: a fixed box over the whole
    // page with its own ADD buttons and prices.
    var boxes = document.body.querySelectorAll("div");
    for (var f = 0; f < boxes.length; f++) {
      var r = boxes[f].getBoundingClientRect();
      if (r.height < window.innerHeight * 0.9 || getComputedStyle(boxes[f]).position !== "fixed") continue;
      if (/₹\s*\d/.test(boxes[f].innerText || "") && addButton(boxes[f])) return boxes[f];
    }
    return null;
  }

  // A picker that is a proper dialog (Instamart), not a plain overlay sheet (Flipkart).
  function isDialog(picker) {
    return picker.matches("[role=dialog], dialog");
  }

  // ADD buttons in a picker: real buttons, and in an overlay sheet the innermost elements reading "ADD".
  function pickerAdds(picker) {
    var sheet = !isDialog(picker);
    return Array.prototype.slice.call(picker.querySelectorAll("button, [role=button], div, span")).filter(function (b) {
      var t = visibleText(b);
      if (isButton(b)) return ADD_RE.test(t) || /^add$/i.test(b.getAttribute("aria-label") || "");
      return sheet && t.length <= 14 && ADD_RE.test(t) && !b.querySelector("div, span") && !isButton(clickable(b));
    }).map(clickable);
  }

  if (args.mode === "variant" || args.mode === "confirm") {
    var picker = openPicker();
    if (!picker) return JSON.stringify({ found: false, picker: false });
    if (args.mode === "confirm") {
      // Confirm may be a plain element (Instamart); take the innermost one with that text.
      var done = Array.prototype.slice.call(picker.querySelectorAll("*")).filter(function (b) {
        return /^(confirm|done|continue|add to cart|add item)$/i.test(visibleText(b));
      }).pop();
      if (done) done = clickable(done);
      if (done) done.click();
      // A sheet without a confirm button (Flipkart) has taken the pack already: tapping the
      // dimmed backdrop above the sheet closes it.
      else if (!isDialog(picker)) {
        var x = window.innerWidth / 2, y = window.innerHeight * 0.15;
        var backdrop = document.elementFromPoint(x, y);
        if (backdrop && picker.contains(backdrop)) {
          var at = { bubbles: true, cancelable: true, clientX: x, clientY: y, pointerId: 1, pointerType: "touch", isPrimary: true, buttons: 1 };
          backdrop.dispatchEvent(new PointerEvent("pointerdown", at));
          at.buttons = 0;
          backdrop.dispatchEvent(new PointerEvent("pointerup", at));
          backdrop.click();
        }
      }
      return JSON.stringify({ found: !!done, picker: true });
    }
    // The row for this pack: start from each main ADD button and climb to the nearest box
    // that shows this price, as long as it holds no other main ADD button.
    var mains = pickerAdds(picker);
    function rowText(a) {
      return ((a.getAttribute("aria-label") || "") + " " + (a.innerText || "")).replace(/,/g, "");
    }
    for (var m = 0; m < mains.length; m++) {
      for (var a = mains[m].parentElement, depth = 0; a && a !== picker && depth < 8; a = a.parentElement, depth++) {
        var others = mains.filter(function (x) { return x !== mains[m] && a.contains(x); }).length;
        // A box with another row's ADD, or in a sheet another row's count, is past this row.
        if (others > 0 || (!isDialog(picker) && stepper(a))) break;
        if (!priceRe || priceRe.test(rowText(a))) {
          press(mains[m]);
          return JSON.stringify({ found: true, picker: true });
        }
      }
    }
    // The pack is already in the cart (Flipkart shows its count in the sheet): press its +.
    if (priceRe && !isDialog(picker)) {
      var pw = document.createTreeWalker(picker, NodeFilter.SHOW_TEXT);
      while (pw.nextNode()) {
        if (!priceRe.test(pw.currentNode.textContent.replace(/,/g, ""))) continue;
        for (var r = pw.currentNode.parentElement, up2 = 0; r && r !== picker && up2 < 6; r = r.parentElement, up2++) {
          if (mains.some(function (x) { return r.contains(x); })) break;
          var rs = stepper(r);
          if (rs && rs.plus) {
            press(rs.plus);
            return JSON.stringify({ found: true, picker: true });
          }
        }
      }
    }
    return JSON.stringify({ found: false, picker: true });
  }

  // Amazon's button text is a box over a hidden submit input, which is what takes the press.
  function submitFor(el) {
    for (var p = el, i = 0; p && i < 3; p = p.parentElement, i++) {
      var input = p.querySelector("input[type=submit]");
      if (input && input.getBoundingClientRect().width > 0) return input;
    }
    return el;
  }

  // Some Flipkart products show Add to cart as a bare cart icon in the bar with "Buy now":
  // the one box there with a picture and no words.
  function cartIconBesideBuyNow() {
    var buy = null;
    var leaves = document.body.querySelectorAll("div, span");
    for (var i = 0; i < leaves.length && !buy; i++) {
      if (!leaves[i].firstElementChild && /^buy now\b/i.test(visibleText(leaves[i]))) buy = leaves[i];
    }
    for (var bar = buy && buy.parentElement, up = 0; bar && up < 12; bar = bar.parentElement, up++) {
      if (bar.getBoundingClientRect().width < window.innerWidth * 0.9) continue;
      var icons = Array.prototype.filter.call(bar.querySelectorAll("div, span, button"), function (e) {
        var r = e.getBoundingClientRect();
        return r.width >= 24 && r.width <= 64 && r.height >= 24 && r.height <= 64 && !e.contains(buy) &&
          !(e.innerText || "").trim() && e.querySelector("svg");
      });
      var outer = icons.filter(function (e) { return !icons.some(function (f) { return f !== e && f.contains(e); }); });
      return outer.length === 1 ? outer[0] : null;
    }
    return null;
  }

  // The count on the site's cart icon at the top of the page, or null.
  function cartBadge() {
    var amazon = document.getElementById("nav-cart-count");
    if (amazon) return parseInt(amazon.textContent, 10);
    var all = document.body.querySelectorAll("div, span");
    for (var i = 0; i < all.length; i++) {
      var e = all[i];
      if (e.firstElementChild || !/^\d{1,2}$/.test((e.textContent || "").trim())) continue;
      var r = e.getBoundingClientRect();
      if (r.width > 0 && r.top >= 0 && r.top < 90 && r.left > window.innerWidth * 0.6) return parseInt(e.textContent, 10);
    }
    return null;
  }

  // Amazon's cart page: one card per line, [id^=sc-active-] with the product's data-asin, holding
  // the count in its quantity box. Saved-for-later cards (sc-saved-) and a line just deleted (its
  // card says "… was removed. Undo", with no quantity) are not lines. Null on other pages.
  function amazonCartLines() {
    if (!/(^|\.)amazon\./i.test(location.hostname) || !/\/cart\b/i.test(location.pathname)) return null;
    // Amazon Now's cart (/tez/browse/cart) is drawn like a quick-commerce site's, with plain
    // steppers: the reader for every other site reads it.
    if (/\/tez\//i.test(location.pathname)) return null;
    var out = [];
    var cards = document.querySelectorAll('[id^="sc-active-"][data-asin]');
    for (var i = 0; i < cards.length; i++) {
      var card = cards[i];
      if (!card.getAttribute("data-asin") || out.some(function (o) { return o.card.contains(card); })) continue;
      var inc = card.querySelector('[aria-label^="increase quantity" i]');
      var box = card.querySelector('input[name="quantityBox"]');
      var said = inc && /quantity is (\d{1,3})\b/i.exec(inc.getAttribute("aria-label") || "");
      var n = box && /^\d{1,3}$/.test(box.value) ? parseInt(box.value, 10) : said ? parseInt(said[1], 10) : 0;
      if (!(n > 0)) continue;
      var dec = card.querySelector('[aria-label^="decrease quantity" i]');
      var del = card.querySelector('button[aria-label^="delete" i]') || card.querySelector('input[name^="submit.delete-active"]');
      out.push({ count: n, plus: inc ? clickable(inc) : null, minus: dec ? clickable(dec) : n === 1 && del ? clickable(del) : null, del: del, card: card });
    }
    return out;
  }

  // The cart icon's count only where the site marks it (Amazon's #nav-cart-count), else null.
  function markedBadge() {
    var el = document.getElementById("nav-cart-count");
    var n = el ? parseInt(el.textContent, 10) : NaN;
    return isNaN(n) ? null : n;
  }

  // Every line's stepper on a cart page, without knowing the product names.
  function cartSteppers() {
    var amazon = amazonCartLines();
    if (amazon) return amazon;
    var found = [];
    function keep(s) {
      // Amazon draws one line's count twice (a label and a spin box) around the same +.
      var known = found.some(function (f) { return f.minus === s.minus || (s.plus && f.plus === s.plus); });
      if (!known) found.push(s);
    }
    // Counts that say themselves in words come first (Instamart's "Current item count is 1"):
    // its spare rolling digits would otherwise look like a list of tiny steppers.
    var said = document.querySelectorAll('[aria-label*="count" i], [aria-label*="quantity" i]');
    for (var i = 0; i < said.length; i++) {
      var sm = /\b(\d{1,2})\b/.exec(said[i].getAttribute("aria-label"));
      if (!sm || sm[1] === "0" || said[i].closest("header, nav, footer, [role=dialog], [role=alertdialog], dialog")) continue;
      for (var b = said[i].parentElement, up = 0; b && b !== document.body && up < 4; b = b.parentElement, up++) {
        var s0 = stepper(b);
        if (!s0 || !s0.minus || s0.minus.closest("[aria-hidden=true]")) continue;
        keep(s0);
        break;
      }
    }
    // Lines with a "Qty: N" picker and a "Remove" link (Flipkart's main cart): the smallest box
    // around each Remove that holds one such line.
    var removes = leavesMatching(document.body, /^remove$/i);
    for (var r = 0; r < removes.length; r++) {
      if (removes[r].closest("header, nav, footer, [role=dialog], [role=alertdialog], dialog")) continue;
      for (var lb = removes[r].parentElement, lu = 0; lb && lb !== document.body && lu < 12; lb = lb.parentElement, lu++) {
        if (leavesMatching(lb, /^qty:?\s*\d{1,2}$/i).length > 1) break;
        var ql = qtyLine(lb);
        if (ql) { keep(ql); break; }
      }
    }
    var walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
    while (walker.nextNode()) {
      var t = walker.currentNode.textContent.trim();
      var el = walker.currentNode.parentElement;
      if (!/^\d{1,2}$/.test(t) || t === "0" || !el || el.getBoundingClientRect().width === 0) continue;
      // Not the cart badge in the site's header or menu, nor anything in a prompt.
      if (el.closest("header, nav, footer, [role=dialog], [role=alertdialog], dialog")) continue;
      // The nearest box around the number that holds a stepper, never a whole list.
      for (var a = el, depth = 0; a && a !== document.body && depth < 6; a = a.parentElement, depth++) {
        if (isList(a)) break;
        var s = stepper(a);
        // Instamart rolls its count like an odometer, with spare digits in hidden boxes beside
        // it; those boxes are not controls. A real − is never hidden from screen readers.
        if (!s || !s.minus || s.minus.closest("[aria-hidden=true]")) continue;
        keep(s);
        break;
      }
    }
    return found;
  }

  // Some sites ask "Remove this item?" when the last one is taken out: say yes.
  function confirmRemoval() {
    var dialogs = document.querySelectorAll("[role=dialog], [role=alertdialog], dialog");
    for (var d = dialogs.length - 1; d >= 0; d--) {
      var box = dialogs[d];
      if (box.getBoundingClientRect().height === 0 || !/remove|delete|clear/i.test(box.innerText || "")) continue;
      var yes = Array.prototype.slice.call(box.querySelectorAll("button, [role=button]")).filter(function (b) {
        return /^(remove|remove item|yes|yes,? remove|delete|ok)$/i.test(visibleText(b));
      }).pop();
      if (yes) {
        yes.click();
        return true;
      }
    }
    // A prompt drawn with plain boxes, no dialog role (Flipkart's "Remove Item / Are you sure you
    // want to remove this item? / Remove / Cancel"): its own Remove, in the smallest box around
    // the question that has one, never a cart line's.
    // Looking at every box on a big page is slow: only when the page asks at all.
    if (!/are you sure you want to (remove|delete)/i.test(document.body.textContent || "")) return false;
    var asks = leavesMatching(document.body, /^are you sure you want to (remove|delete)\b/i);
    for (var a = 0; a < asks.length; a++) {
      for (var box2 = asks[a].parentElement, up2 = 0; box2 && box2 !== document.body && up2 < 6; box2 = box2.parentElement, up2++) {
        if (box2.getBoundingClientRect().height > window.innerHeight * 0.6) break;
        var yes2 = leavesMatching(box2, /^(remove|yes,? remove|delete)$/i);
        if (yes2.length === 1) {
          press(yes2[0]);
          return true;
        }
      }
    }
    return false;
  }

  // "items" reads what each cart line is: name, count, the price it shows, its pack size and
  // its product link, so a cart the shopper filled by hand can be compared. Reads only.
  if (args.mode === "items") {
    var all = cartSteppers();
    // Text that belongs to the whole cart or a shipment, never to one line: the box stops below it.
    var BILL_RE = /\b(bill (details|summary)|price details|order summary|to pay|grand total|total amount|proceed to|place order|checkout|add more items|forgot something|delivering in|delivery in \d|shipment of|\d+ items? in cart)\b/i;
    var NOISE_RE = /^(remove|delete|save for later|move to wishlist|share|see more like this|add|add more items|forgot something\??|schedule|\d+ items?|edit|change|free|in stock|out of stock|only \d+ left.*|qty:?.*|eligible for .*|deliver.*|delivery.*|gift.*|\d+% off.*|you sav.*|saved?\b.*|mrp\b.*|inclusive of.*|sold by.*|seller:.*|size:.*|colou?r:.*|\d+ (mins?|minutes|hrs?|hours).*|sponsored|bestseller|offer.*|coupon.*|cashback.*)$/i;
    // Links to search, the cart or the home page are buttons, not the product.
    function productLink(a) {
      var path = (a.pathname || "").replace(/\/+$/, "");
      return path !== "" && !/^\/(search|s|cart|checkout|viewcart|gp\/cart.*)$/i.test(path) && !/[?&](q|query|k)=/.test(a.search || "");
    }
    var SIZE_RE = /^\(?\s*(\d+(\.\d+)?\s*(x|×)\s*)?\d+(\.\d+)?\s*(g|gm|gms|grams?|kg|ml|l|ltr|litres?|liters?|pcs?|pieces?|units?|pack|packs|n|dozen|sheets|rolls|tablets|capsules)\b.{0,30}$/i;
    var AMOUNT_RE = /^(₹|rs\.?|inr)?\s*(\d[\d,]*(\.\d{1,2})?)$/i;
    var UPSELL_RE = /^(swap\b.*|upgrade\b.*|frequently bought.*|you might also like.*|similar products?|customers also.*|try this.*)$/i;
    var CHROME = "header, nav, footer, [role=dialog], [role=alertdialog], dialog";
    function otherControl(box, s) {
      return all.some(function (o) { return o !== s && ((o.minus && box.contains(o.minus)) || (o.plus && box.contains(o.plus))); });
    }
    // The biggest box around a line's stepper that holds no other line and no bill.
    function lineBox(s) {
      if (s.card) return s.card;
      var box = s.minus || s.plus;
      for (var up = 0; up < 14; up++) {
        var p = box.parentElement;
        if (!p || p === document.body || p.matches(CHROME) || otherControl(p, s)) break;
        var text = p.innerText || "";
        if (text.length > 900 || BILL_RE.test(text) || p.getBoundingClientRect().height > window.innerHeight * 0.7) break;
        box = p;
      }
      return box;
    }
    // The stepper itself, whose count isn't a price.
    function stepperBox(s) {
      if (!s.minus || !s.plus) return s.minus || s.plus;
      for (var b = s.minus.parentElement, up = 0; b && up < 5; b = b.parentElement, up++) if (b.contains(s.plus)) return b;
      return s.minus;
    }
    function struck(el) {
      for (var e = el, up = 0; e && up < 3; e = e.parentElement, up++) {
        if (/^(DEL|S|STRIKE)$/.test(e.tagName) || /line-through/.test(getComputedStyle(e).textDecorationLine || "")) return true;
      }
      return false;
    }
    function firstLine(t) {
      return t.split("\n").map(function (x) { return x.trim(); }).filter(function (x) { return x; })[0] || "";
    }
    var lines = all.map(function (s) {
      var box = lineBox(s);
      var skip = stepperBox(s);
      var name = "", link = null, size = null, rupee = [], bare = [], mrp = null;
      // Amazon names the line in its title link.
      var title = s.card && s.card.querySelector(".sc-product-title");
      if (title) {
        name = firstLine(title.innerText || title.textContent || "");
        var titleLink = title.closest("a[href]") || title.querySelector("a[href]");
        if (titleLink) link = titleLink.href;
      }
      // A product link with words in it is the line's name on most sites.
      var links = Array.prototype.filter.call(box.querySelectorAll("a[href]"), productLink);
      for (var i = 0; i < links.length && !name; i++) {
        var lt = firstLine(visibleText(links[i]));
        if (lt.length >= 6 && !NOISE_RE.test(lt) && !AMOUNT_RE.test(lt)) { name = lt; link = links[i].href; }
      }
      if (!link && links.length) link = links[0].href;
      var longest = "";
      var tw = document.createTreeWalker(box, NodeFilter.SHOW_TEXT);
      while (tw.nextNode()) {
        var el = tw.currentNode.parentElement;
        var t = tw.currentNode.textContent.replace(/ /g, " ").trim();
        if (!t || !el || el.getBoundingClientRect().width === 0 || (skip && skip.contains(el))) continue;
        // A suggestion inside the line (Zepto's "Swap & go premium") is another product: stop.
        if (UPSELL_RE.test(t)) break;
        // Amazon writes each price twice, "₹99.00" and "₹99 . 00" split up: the whole one is enough.
        if (s.card && (rupee.length || mrp !== null) && /^\.?\s*\d{2}$|^\.$/.test(t)) continue;
        var m = AMOUNT_RE.exec(t);
        if (m) {
          var value = parseFloat(m[2].replace(/,/g, ""));
          if (!(value > 0)) continue;
          if (struck(el)) { if (mrp === null) mrp = value; }
          else if (m[1]) rupee.push(value);
          else bare.push(value);
          continue;
        }
        if (SIZE_RE.test(t)) { if (!size) size = t; continue; }
        if (t.length < 3 || NOISE_RE.test(t)) continue;
        if (t.length > longest.length) longest = t;
      }
      // Instamart draws the rupee sign with CSS: bare numbers count only when no line says ₹.
      var prices = rupee.length ? rupee : bare;
      if (!name) {
        var img = box.querySelector("img[alt]");
        var alt = img ? (img.getAttribute("alt") || "").trim() : "";
        name = longest.length >= 6 ? longest : alt;
      }
      return {
        name: name.slice(0, 200),
        count: s.count,
        price: prices.length ? prices[0] : null,
        mrp: mrp,
        size: size,
        link: link,
        text: (box.innerText || "").replace(/\s+/g, " ").trim().slice(0, 300)
      };
    });
    return JSON.stringify({ lines: lines, units: lines.reduce(function (n, l) { return n + l.count; }, 0) });
  }

  // "lines" reads a cart page's lines; "removeOne" takes one item out of the first line.
  // "confirmRemove" says yes to a "Remove this item?" prompt that a − or Remove just opened
  // (Flipkart's): until then the line is still in the cart, only hidden behind the prompt.
  if (args.mode === "confirmRemove") {
    return JSON.stringify({ found: confirmRemoval(), count: 0, canAdd: false, canPlus: false, outOfStock: false });
  }

  if (args.mode === "lines" || args.mode === "removeOne") {
    if (args.mode === "removeOne" && confirmRemoval()) {
      return JSON.stringify({ lines: -1, units: -1, pressed: true });
    }
    var steps = cartSteppers();
    var units = steps.reduce(function (n, s) { return n + s.count; }, 0);
    var pressed = false;
    if (args.mode === "removeOne" && steps.length) {
      press(steps[0].minus);
      pressed = true;
    }
    return JSON.stringify({ lines: steps.length, units: units, pressed: pressed });
  }

  // A product's own page, for sites whose search cards have no ADD (Flipkart), or whose card
  // ADD is for a quick-delivery service with its own cart (Amazon Now): "page" reads whether it
  // has an "Add to cart" button or already says "Go to cart", and "pageAdd" presses Add to cart.
  // Only that button: never "Buy now". Returns the card fields plus badge, the count on the
  // site's cart icon, which shows an add on pages that don't say "Go to cart".
  if (args.mode === "page" || args.mode === "pageAdd") {
    // Normal delivery: Amazon's "Ways to buy" starts on "within 9 mins" (Amazon Now) over
    // "Sat, 28 Nov". Choosing an option adds nothing; the next read sees the page after it.
    var QUICK_RE = /^within \d+ ?(?:mins?|minutes|hrs?|hours)\b/i;
    var DATED_RE = /\b(?:\d{1,2} (?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)|today|tomorrow)\b/i;
    var radios = document.querySelectorAll("[role=radio]");
    var quickChosen = false, normal = null;
    for (var o = 0; o < radios.length; o++) {
      var rt = visibleText(radios[o]);
      // Amazon also tags each way to buy: "ALM" is Amazon Now (its local market), "NEW" normal delivery.
      var kind = radios[o].getAttribute("data-csa-c-buying-option-type") || "";
      if (QUICK_RE.test(rt) || kind === "ALM") quickChosen = quickChosen || radios[o].getAttribute("aria-checked") === "true";
      else if (!normal && (DATED_RE.test(rt) || kind === "NEW")) normal = radios[o];
    }
    if (quickChosen && normal) {
      press(normal);
      return JSON.stringify({ found: true, live: false, count: 0, canAdd: false, canPlus: false, outOfStock: false, badge: cartBadge() });
    }
    var toCart = null, goToCart = false, sawNow = false;
    var controls = document.body.querySelectorAll("button, [role=button], input[type=submit], input[type=button], div, span, h4");
    for (var n = controls.length - 1; n >= 0; n--) {
      var x = controls[n];
      var isInput = x.tagName === "INPUT";
      if (!isInput && x.firstElementChild) continue;
      var label = isInput ? (x.value || "").trim() : visibleText(x);
      if (!label || label.length > 14 || x.getBoundingClientRect().width === 0) continue;
      if (/^(go to (cart|bag)|added to cart)$/i.test(label)) goToCart = true;
      else if (!toCart && /^add to (cart|bag)$/i.test(label)) {
        var button = isInput ? x : submitFor(clickable(x));
        // Amazon Now's own button fills its own cart: use it only on Amazon Now's pages.
        if (nowButton(x) || nowButton(button)) sawNow = true;
        else toCart = button;
      }
    }
    // The icon takes only a real finger, not a press from a script: the app taps it at "tap"
    // (page pixels). Once added it gets a tick, so "mark", how many shapes it draws, changes.
    var icon = !toCart && !goToCart ? cartIconBesideBuyNow() : null;
    if (icon) toCart = icon;
    // Amazon.in with only Amazon Now on offer: its Add to cart fills the Amazon Now cart, so it
    // isn't pressed, and the app says why.
    var nowOnly = !goToCart && !toCart && sawNow && !normal;
    // Normal delivery is on offer and chosen, but the page still shows Amazon Now's button: it
    // is still swapping them. Wait for the next read rather than give up.
    if (!goToCart && !toCart && sawNow && normal) {
      return JSON.stringify({ found: true, live: false, count: 0, canAdd: false, canPlus: false, outOfStock: false, badge: cartBadge() });
    }
    var pageLive = live(toCart);
    var tap = null;
    if (args.mode === "pageAdd" && toCart && pageLive && !goToCart) {
      if (icon) {
        var ib = icon.getBoundingClientRect();
        tap = { x: ib.left + ib.width / 2, y: ib.top + ib.height / 2, width: window.innerWidth, height: window.innerHeight };
      } else {
        // Into view first, as a finger would find it: on Flipkart's desktop page it sits far down.
        if (toCart.scrollIntoView) toCart.scrollIntoView({ block: "center" });
        press(toCart);
      }
    }
    return JSON.stringify({
      found: !!toCart || goToCart,
      live: pageLive,
      count: goToCart ? 1 : 0,
      canAdd: !!toCart && !goToCart,
      canPlus: false,
      outOfStock: !toCart && !goToCart && OOS_RE.test((document.body.innerText || "").slice(0, 3000)),
      badge: cartBadge(),
      mark: icon ? icon.querySelectorAll("svg, path, circle").length : null,
      tap: tap,
      nowOnly: nowOnly
    });
  }

  var cards = findCards();
  function priceIn(el) {
    return !priceRe || priceRe.test((el.innerText || "").replace(/,/g, ""));
  }
  var card = null;
  for (var i = 0; i < cards.length && !card; i++) {
    // The price can sit just outside the part holding the name and button (Instamart):
    // look a little higher, while still inside this one product's card.
    for (var c = cards[i], up = 0; c && c !== document.body && up < 6; c = c.parentElement, up++) {
      if (up > 0 && (controlCount(c) > 1 || isList(c))) break;
      if (priceIn(c)) { card = c; break; }
    }
  }
  if (!card) {
    return JSON.stringify({ found: false, count: 0, canAdd: false, canPlus: false, outOfStock: false, cardText: null, candidates: cards.length, badge: markedBadge() });
  }
  // On Amazon's cart page a line is its whole card: a smaller box around the name and price
  // reads the price ("₹60 . 00") as a count, and has neither the quantity nor Delete.
  var amazonLine = card.closest && card.closest('[id^="sc-active-"][data-asin]');
  if (amazonLine && amazonLine.getAttribute("data-asin")) card = amazonLine;

  // Amazon cards that offer Amazon Now as well as normal delivery ("One-time purchase") have
  // buttons for Amazon Now only, which fill a separate cart: normal delivery is added from the
  // product page instead. So are cards whose only button is Amazon Now's ("delivery within 9
  // mins"): its form posts to the local-market cart. Not on Amazon Now's own pages (/tez/).
  var quickOnly = /\bone-time purchase\b/i.test(card.innerText || "") || nowOnlyAdd(card);
  var step = quickOnly ? null : stepper(card);
  var add = step || quickOnly ? null : addButton(card);
  var count = step ? step.count : 0;

  // A list can be drawn again just after it appears (Flipkart), replacing every card: only press
  // a card that an earlier run saw too, so it isn't about to be thrown away.
  var seen = card.hasAttribute("data-oc-seen");
  if (!seen && window.__ocMarkedLoaded && !window.__ocRedrawnAt) window.__ocRedrawnAt = Date.now();
  if (document.readyState === "complete") window.__ocMarkedLoaded = true;
  card.setAttribute("data-oc-seen", "1");
  var ready = args.force || (seen && settled() && live(add || (step && (step.plus || step.minus))));

  // "open" taps the card's name, as a finger would, for sites whose products have no page of
  // their own and open over the search instead (Amazon Now). Never its ADD or stepper.
  if (args.mode === "open") {
    var opened = false;
    if (ready) {
      var named = null;
      var want = norm(args.name);
      var inside = card.querySelectorAll("*");
      for (var q = 0; q < inside.length; q++) {
        var t = inside[q];
        if (t.closest("button") || (add && add.contains(t)) || (step && ((step.plus && step.plus.contains(t)) || (step.minus && step.minus.contains(t))))) continue;
        // The innermost box holding just the name.
        if (norm(t.textContent) === want && (!named || named.contains(t))) named = t;
      }
      var target = named || card.querySelector("img") || card;
      if (target.scrollIntoView) target.scrollIntoView({ block: "center" });
      press(target);
      opened = true;
    }
    return JSON.stringify({ found: true, live: opened, count: count, canAdd: false, canPlus: false, outOfStock: false });
  }

  if (ready) {
    if (args.mode === "add" && add) press(add);
    else if (args.mode === "plus" && step && step.plus) press(step.plus);
    else if (args.mode === "minus" && step && step.minus) press(step.minus);
    // The whole line out, for a count a seller's minimum quantity won't let − lower.
    else if (args.mode === "delete" && step && step.del) press(step.del);
  }
  var least = /minimum quantity(?: required)?:?\s*(\d{1,3})\b/i.exec(card.innerText || "");

  return JSON.stringify({
    found: true,
    live: ready,
    count: count,
    canAdd: !!add,
    canPlus: !!(step && step.plus),
    canMinus: !!(step && step.minus),
    canDelete: !!(step && step.del),
    minQty: least ? parseInt(least[1], 10) : null,
    // The count on the site's cart icon, where it is reliably marked (Amazon's): an add shows
    // there even when the card can't show it.
    badge: markedBadge(),
    outOfStock: !add && !step && OOS_RE.test(card.innerText || ""),
    cardText: norm(card.innerText).slice(0, 120)
  });
})(__OC_ARGS__);
