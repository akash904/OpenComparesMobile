/*
 * Open Compares price extractor.
 *
 * Runs inside a marketplace page and returns the product cards it can see, as JSON.
 * It does not depend on any one site's markup: it finds rupee prices, then grows each
 * price into the smallest surrounding element that looks like a single product card.
 * Raw text is returned; the app parses and normalises the numbers.
 *
 * Returns: JSON string {url, title, products: [{name, priceText, mrpText, discountText,
 *          quantityText, etaText, inStock, canAdd, link, top}], scannedPrices}
 */
(function () {
  // What the app learned about this site's product cards from earlier reads ({card: selector}),
  // tried before growing a card from each price; null when nothing is learned yet.
  var HINT = /*OC_HINT*/null;
  var viaHint = 0;
  // Null for the usual read. "outline": the results' text lines, numbered, for ChatGPT to say
  // which are which when the usual read fails. {labels: [...]}: ChatGPT's answer, each product's
  // line numbers ({name, price, mrp, size}), read into products as usual.
  var MODE = /*OC_MODE*/null;
  var MAX_PRODUCTS = 40;
  var PRICE_RE = /^(?:₹|rs\.?|inr)\s?\d[\d,]*(?:\.\d{1,2})?$/i;
  // "Rs" and "INR" only as words: "Years 2-3" is no price.
  var PRICE_IN_TEXT_RE = /(?:₹|\b(?:rs\.?|inr))\s?\d[\d,]*(?:\.\d{1,2})?/gi;
  var QTY_RE = /\b\d+(?:\.\d+)?\s?(?:x\s?\d+(?:\.\d+)?\s?)?(?:g|gm|gms|grams?|kg|kgs|ml|l|ltr|litres?|liters?|pc|pcs|pieces?|pack|units?|dozen|tabs?|tablets?|caps?|sachets?)\b(?:\s?(?:x|×)\s?\d+)?/i;
  var DISCOUNT_RE = /\b\d{1,2}\s?%\s?off\b|₹\s?\d[\d,]*\s?off\b/i;
  var ETA_RE = /\b\d{1,3}\s?(?:mins?|minutes|hrs?|hours)\b/i;
  var OOS_RE = /out of stock|sold out|notify me|currently unavailable|not available/i;
  var ADD_RE = /^(?:add|add to cart|add to bag|\+ ?add|add\s*\+)$/i;
  var NOISE_LINE_RE = /^(?:add|add to cart|add to bag|sponsored|ad|bestseller|bank offer|new|off|options?|\d+ options?|view similar|save for later|buy now|notify(?: me)?|sold out|one-time purchase|subscribe & save|amazon now|prime|\+|−|-)$/i;
  // Cart and checkout bars carry a price but are not products.
  var NOT_A_PRODUCT_RE = /^(?:view cart|go to cart|cart|proceed|checkout|place order|pay|total|subtotal|bill details|item total|unlock free delivery|get free delivery|free delivery)\b/i;
  var QTY_ALL_RE = new RegExp(QTY_RE.source, "gi");
  var WEIGHT_VOLUME_RE = /\d\s?(?:x\s?\d+(?:\.\d+)?\s?)?(?:g|gm|gms|grams?|kg|kgs|ml|l|ltr|litres?|liters?)\b/i;
  var LOGIN_RE = /\blog ?in\b|\bsign ?in\b/i;
  // Pages that want a delivery address before showing products (Flipkart Minutes).
  // Amazon Now, out of its area or hours: "Your current location is unserviceable".
  var LOCATION_WALL_RE = /select (a |your )?delivery (address|location)|use my current location|enter (your )?(delivery )?(pincode|location|address)|location is (currently )?unserviceable/i;

  function text(el) {
    var t = (el.innerText !== undefined ? el.innerText : el.textContent) || "";
    return t.replace(/ /g, " ").trim();
  }

  function isStruck(el) {
    for (var e = el, i = 0; e && i < 3; e = e.parentElement, i++) {
      var tag = e.tagName;
      if (tag === "DEL" || tag === "S" || tag === "STRIKE") return true;
      var style = window.getComputedStyle ? getComputedStyle(e) : null;
      if (style && /line-through/.test(style.textDecorationLine || style.textDecoration || "")) return true;
      // Amazon draws its line with a pseudo-element, and marks the price instead.
      if (e.getAttribute && e.getAttribute("data-a-strike") === "true") return true;
    }
    // A price labelled as the list price ("M.R.P: ₹3,999") is not what the shopper pays.
    var label = el.parentElement && el.parentElement.parentElement ? text(el.parentElement.parentElement) : "";
    return /^(?:m\.?r\.?p\.?|list price)\b/i.test(label) && label.length < 40;
  }

  function visible(el) {
    if (!el.getBoundingClientRect) return true;
    // Zepto wraps names in display:contents spans, which have no box of their own.
    while (el.parentElement && window.getComputedStyle && getComputedStyle(el).display === "contents") el = el.parentElement;
    var r = el.getBoundingClientRect();
    if (!(r.width > 0 && r.height > 0)) return false;
    // Amazon repeats each price for screen readers in a see-through copy (.a-offscreen).
    for (var e = el, i = 0; e && i < 3; e = e.parentElement, i++) {
      if (window.getComputedStyle && getComputedStyle(e).opacity === "0") return false;
    }
    return true;
  }

  // "₹21 OFF" is a saving, not a price. Zepto splits it into "₹21" and "OFF".
  function isSaving(el) {
    var next = el.nextElementSibling || (el.nextSibling && el.nextSibling.nodeType === 3 ? el.nextSibling : null);
    var nextText = next ? (next.textContent || "").trim() : "";
    if (/^off\b/i.test(nextText)) return true;
    var parentText = el.parentElement ? (el.parentElement.textContent || "").replace(/\s+/g, " ").trim() : "";
    if (/^(?:save\s)?(?:₹|rs\.?)\s?\d[\d,]*(?:\.\d+)?\s?off$/i.test(parentText)) return true;
    // A lower price with a condition ("₹1,044 with Bank offer", "₹996 Unbeatable deal", Flipkart) is
    // not the listed price.
    for (var e = el.parentElement, i = 0; e && i < 2; e = e.parentElement, i++) {
      var t = (e.textContent || "").replace(/\s+/g, " ").trim();
      if (t.length < 70 && /\bbank offer\b|\bwith (?:coupon|offer)\b|\bunbeatable deal\b/i.test(t)) return true;
    }
    return false;
  }

  var BARE_NUMBER_RE = /^\d[\d,]*(?:\.\d{1,2})?$/;

  // Some sites (e.g. Instamart) draw the rupee sign with CSS (::before) next to a bare number.
  function cssCurrency(el) {
    if (!window.getComputedStyle) return false;
    for (var e = el, i = 0; e && i < 2; e = e.parentElement, i++) {
      var before = getComputedStyle(e, "::before").content || "";
      var after = getComputedStyle(e, "::after").content || "";
      if (/₹|rs\.?|inr/i.test(before + after)) return true;
    }
    return false;
  }

  function amount(t) {
    var m = t.replace(/,/g, "").match(/\d+(?:\.\d+)?/);
    return m ? parseFloat(m[0]) : NaN;
  }

  // 1. Smallest elements whose whole text is a single price.
  var priceEls = [];
  var all = document.body ? document.body.getElementsByTagName("*") : [];
  for (var i = 0; i < all.length; i++) {
    var el = all[i];
    if (/^(SCRIPT|STYLE|NOSCRIPT|SVG|PATH|OPTION|SELECT)$/i.test(el.tagName)) continue;
    var t = (el.textContent || "").replace(/ /g, " ").trim();
    if (t.length === 0 || t.length > 24) continue;
    if (!PRICE_RE.test(t)) {
      // A bare number only counts as a price when the page draws a rupee sign beside it.
      if (t.length > 9 || !BARE_NUMBER_RE.test(t) || el.firstElementChild || !cssCurrency(el)) continue;
      t = "₹" + t;
    }
    var childHasIt = false;
    for (var c = el.firstElementChild; c; c = c.nextElementSibling) {
      if ((c.textContent || "").replace(/ /g, " ").trim() === t) { childHasIt = true; break; }
    }
    if (childHasIt || !visible(el) || isSaving(el)) continue;
    priceEls.push({ el: el, text: t, value: amount(t), struck: isStruck(el) });
  }

  if (MODE === "outline") return outline();

  /*
   * The results' text, line by line, for ChatGPT: only the part of the page that holds most of
   * its prices (so no header, address bar or menus), and no line that looks like an address or
   * an account. Struck-through prices are marked ~~like this~~. The lines' elements are kept in
   * the page for a labels read to find them again.
   */
  function outline() {
    var sell = priceEls.filter(function (p) { return !p.struck; });
    if (!sell.length) return JSON.stringify({ lines: [] });
    function pricesIn(el) {
      var n = 0;
      for (var i = 0; i < sell.length; i++) if (el.contains(sell[i].el)) n++;
      return n;
    }
    var area = document.body;
    for (var depth = 0; depth < 40; depth++) {
      var next = null;
      for (var c = area.firstElementChild; c; c = c.nextElementSibling) {
        if (pricesIn(c) >= 0.7 * sell.length) { next = c; break; }
      }
      if (!next) break;
      area = next;
    }
    var PRIVATE_RE = /\b\d{6}\b|\b(?:deliver(?:y|ing)? (?:to|at)|address|pincode|log ?in|sign ?in|account|my orders|wallet)\b|^hi,/i;
    var els = [], lines = [], chars = 0;
    var walker = document.createTreeWalker(area, NodeFilter.SHOW_TEXT);
    while (walker.nextNode() && lines.length < 320 && chars < 14000) {
      var el = walker.currentNode.parentElement;
      if (!el || /^(SCRIPT|STYLE|NOSCRIPT|TEMPLATE)$/.test(el.tagName)) continue;
      // A price split into "₹" and "33" is one line, its whole element.
      for (var k = 0; k < priceEls.length; k++) {
        if (priceEls[k].el !== el && priceEls[k].el.contains(el)) { el = priceEls[k].el; break; }
      }
      if (els.indexOf(el) >= 0 || !visible(el)) continue;
      var line = (el.textContent || "").replace(/\s+/g, " ").trim();
      if (!line || PRIVATE_RE.test(line)) continue;
      if (line.length > 160) line = line.slice(0, 160) + "…";
      var pe = null;
      for (var m = 0; m < priceEls.length; m++) if (priceEls[m].el === el) { pe = priceEls[m]; break; }
      if (pe && pe.struck) line = "~~" + line + "~~";
      els.push(el);
      lines.push(line);
      chars += line.length;
    }
    window.__ocOutline = els;
    return JSON.stringify({ lines: lines });
  }

  // Selling prices (not struck through) inside an element.
  function sellingPricesIn(container) {
    var n = 0;
    for (var k = 0; k < priceEls.length; k++) {
      if (!priceEls[k].struck && container.contains(priceEls[k].el)) n++;
    }
    return n;
  }

  // Search results that mark their own cards. Amazon's can hold two prices (Amazon Now and
  // a normal delivery), which would otherwise split one product in two; the first is used.
  // Prices outside them are adverts and carousels.
  var MARKED_CARD = '[data-component-type="s-search-result"]';
  var marked = document.querySelector(MARKED_CARD) !== null;

  function normalPrice(card) {
    var label = null;
    var walker = document.createTreeWalker(card, NodeFilter.SHOW_TEXT);
    while (walker.nextNode() && !label) {
      if (/^one-time purchase$/i.test(walker.currentNode.textContent.trim())) label = walker.currentNode;
    }
    for (var k = 0; label && k < priceEls.length; k++) {
      var el = priceEls[k].el;
      if (!priceEls[k].struck && card.contains(el) && label.compareDocumentPosition(el) & Node.DOCUMENT_POSITION_FOLLOWING) return priceEls[k];
    }
    return null;
  }

  // The selling price of a card that shows more than one: the one in clearly bigger type than
  // every other; null when two are the same size.
  function mainPrice(card) {
    var inCard = [];
    for (var k = 0; k < priceEls.length; k++) {
      if (!priceEls[k].struck && card.contains(priceEls[k].el)) {
        inCard.push({ pe: priceEls[k], size: parseFloat(getComputedStyle(priceEls[k].el).fontSize) || 0 });
      }
    }
    inCard.sort(function (x, y) { return y.size - x.size; });
    if (inCard.length < 2 || inCard[0].size < inCard[1].size * 1.15) return null;
    return inCard[0].pe;
  }

  /*
   * Cards from ChatGPT's labels: each product's name and price lines (from the outline), and
   * the element that holds them both, grown while it takes in no other product's price, so it
   * has the photo and the add button too.
   */
  function labelledCards() {
    var els = window.__ocOutline || [];
    var labelled = [];
    for (var i = 0; i < MODE.labels.length; i++) {
      var lab = MODE.labels[i];
      var nameEl = els[lab.name], priceEl = els[lab.price];
      if (!nameEl || !priceEl || !document.body.contains(nameEl) || !document.body.contains(priceEl)) continue;
      labelled.push({ lab: lab, nameEl: nameEl, priceEl: priceEl });
    }
    function holdsOther(el, own) {
      for (var j = 0; j < labelled.length; j++) {
        if (labelled[j] !== own && (el.contains(labelled[j].priceEl) || el.contains(labelled[j].nameEl))) return true;
      }
      return false;
    }
    for (var q = 0; q < labelled.length; q++) {
      var l = labelled[q];
      var card = l.nameEl;
      while (card && !card.contains(l.priceEl)) card = card.parentElement;
      if (!card || card === document.body || holdsOther(card, l)) continue;
      // Grown while it takes in no other product: none labelled, and no price it hasn't got
      // (products ChatGPT wasn't shown, past the outline's end, have prices too).
      while (card.parentElement && card.parentElement !== document.body && !holdsOther(card.parentElement, l) &&
        sellingPricesIn(card.parentElement) === sellingPricesIn(card)) card = card.parentElement;
      if (seen.indexOf(card) >= 0) continue;
      var found = null;
      for (var k = 0; k < priceEls.length; k++) {
        if (priceEls[k].el === l.priceEl || l.priceEl.contains(priceEls[k].el)) { found = priceEls[k]; break; }
      }
      var pt = (l.priceEl.textContent || "").replace(/\s+/g, " ").trim();
      if (!found) found = { el: l.priceEl, text: pt, value: amount(pt), struck: false };
      var mrpEl = lab_(l.lab.mrp), sizeEl = lab_(l.lab.size);
      seen.push(card);
      cards.push({
        card: card, price: found,
        name: (l.nameEl.textContent || "").replace(/\s+/g, " ").trim(),
        mrp: mrpEl ? (mrpEl.textContent || "").replace(/\s+/g, " ").trim() : null,
        size: sizeEl ? (sizeEl.textContent || "").replace(/\s+/g, " ").trim() : null
      });
    }
    function lab_(n) { return typeof n === "number" && els[n] && document.body.contains(els[n]) ? els[n] : null; }
  }

  // 2. Grow each selling price into the largest ancestor that still holds just one product.
  var cards = [];
  var seen = [];
  if (MODE && MODE.labels) labelledCards();
  for (var p = 0; !(MODE && MODE.labels) && p < priceEls.length; p++) {
    var pe = priceEls[p];
    if (pe.struck) continue;
    var card = null, fromHint = false;
    if (marked) {
      card = pe.el.closest(MARKED_CARD);
      if (!card) continue;
      // A card offering Amazon Now as well: the normal delivery price, after "One-time purchase".
      var oneTime = seen.indexOf(card) < 0 && /\bone-time purchase\b/i.test(text(card)) ? normalPrice(card) : null;
      if (oneTime) pe = oneTime;
    } else {
      // The learned card first: it holds a card together where growing would stop short.
      if (HINT && HINT.card) {
        var h = null;
        try { h = pe.el.closest(HINT.card); } catch (e) { HINT = null; }
        if (h && h !== document.body && seen.indexOf(h) < 0) {
          var n = sellingPricesIn(h);
          // A card showing a smaller second price too (a unit price): its selling price is the
          // biggest. Prices of one size are two products in one box: the hint doesn't fit.
          var main = n === 1 ? pe : n <= 3 ? mainPrice(h) : null;
          if (main) { pe = main; card = h; fromHint = true; }
        }
      }
      if (!card) {
        for (var a = pe.el.parentElement, depth = 0; a && a !== document.body && depth < 10; a = a.parentElement, depth++) {
          if (sellingPricesIn(a) > 1) break;
          card = a;
        }
      }
    }
    if (!card || seen.indexOf(card) >= 0) continue;
    // A card needs some descriptive text besides prices.
    var raw = text(card);
    if (raw.replace(PRICE_IN_TEXT_RE, "").replace(/[^a-z]/gi, "").length < 4) continue;
    seen.push(card);
    cards.push({ card: card, price: pe, fromHint: fromHint });
  }

  // 2b. Learn how this site marks its cards, for the next read: a selector built only from
  // markers that last (test ids, roles, data attributes, readable class names; never the
  // hashed class names sites regenerate on every release) that finds the same cards from
  // their prices. The app keeps it only if this read passes its checks.
  var MIN_TO_LEARN = 4;
  var LEARN_SHARE = 0.8;
  var STABLE_ATTRS = /^(data-testid|data-test|data-component-type|role|itemtype|itemprop)$/;
  function hashedClass(c) {
    if (/^sc-/.test(c) || /^css-/.test(c)) return true;
    return c.split(/[-_]+/).some(function (s) {
      return /\d/.test(s) && /[a-z]/i.test(s) && s.length >= 5 || /^(?=.*[A-Z])(?=.*[a-z])[A-Za-z]{5,7}$/.test(s);
    });
  }
  function markers(e) {
    var out = [];
    for (var i = 0; i < e.attributes.length && out.length < 6; i++) {
      var at = e.attributes[i], n = at.name, v = at.value || "";
      if (STABLE_ATTRS.test(n)) {
        if (v && v.length <= 40 && !/\d{3,}/.test(v)) out.push("[" + n + '="' + v.replace(/["\\]/g, "\\$&") + '"]');
      } else if (/^data-[a-z-]{2,24}$/.test(n) && !/^data-(v-|reactid|reactroot|index|idx|position|pos)/.test(n)) {
        out.push("[" + n + "]");
      }
    }
    var cls = typeof e.className === "string" ? e.className.trim().split(/\s+/) : [];
    for (var j = 0; j < cls.length && out.length < 8; j++) {
      var c = cls[j];
      if (/^[a-z][a-z0-9]*(?:(?:-{1,2}|_{1,2})[a-z0-9]+)+$/i.test(c) && !hashedClass(c)) out.push("." + CSS.escape(c));
    }
    return out;
  }
  // An element inside a card that holds nearly all of it (Blinkit marks the box one level in).
  function wholeCard(el, card) {
    return el === card || el.contains(card) ||
      card.contains(el) && (el.textContent || "").length >= 0.8 * (card.textContent || "").length;
  }
  // A card whose selling price is [price]: its only one, or clearly the biggest of a few.
  function holdsOnePrice(el, price) {
    var n = sellingPricesIn(el);
    if (n === 1) return true;
    var main = n <= 3 ? mainPrice(el) : null;
    return !!main && main.el === price.el;
  }
  // How learning went, for reports: selectors tried, and the best share of cards one found.
  var learnInfo = { tried: 0, bestShare: 0, bestTried: null };
  function learnCard() {
    if (marked || cards.length < MIN_TO_LEARN || !window.CSS || !CSS.escape) return null;
    var candidates = [];
    for (var ci = 0; ci < cards.length && ci < 5; ci++) {
      var cardEl = cards[ci].card;
      var top = cardEl.parentElement && cardEl.parentElement.parentElement;
      for (var e = cards[ci].price.el; e && e !== document.body && e !== top; e = e.parentElement) {
        if (!wholeCard(e, cardEl)) continue;
        var tag = e.tagName.toLowerCase();
        var m = markers(e);
        for (var x = 0; x < m.length; x++) {
          candidates.push(tag + m[x]);
          for (var y = x + 1; y < m.length && y < 4; y++) candidates.push(tag + m[x] + m[y]);
        }
      }
    }
    var best = null, bestScore = -1;
    var tried = {};
    for (var k = 0; k < candidates.length && k < 60; k++) {
      var sel = candidates[k];
      if (tried[sel]) continue;
      tried[sel] = true;
      var good = 0;
      try {
        for (var q2 = 0; q2 < cards.length; q2++) {
          var hit = cards[q2].price.el.closest(sel);
          if (hit && hit !== document.body && wholeCard(hit, cards[q2].card) && holdsOnePrice(hit, cards[q2].price)) good++;
        }
      } catch (err) { continue; }
      var share = good / cards.length;
      learnInfo.tried++;
      if (share > learnInfo.bestShare) { learnInfo.bestShare = Math.round(share * 100) / 100; learnInfo.bestTried = sel; }
      if (share < LEARN_SHARE) continue;
      // Most cards found first, then markers meant for it (test ids), then any attribute over
      // styling classes ("tw-px-3" is padding, and changes with the look), then the shorter.
      var score = share * 100 + (/\[(data-testid|data-test|data-component-type|itemtype)=/.test(sel) ? 5 : 0) +
        (/\[/.test(sel) ? 3 : 0) - (/\.tw-/.test(sel) ? 2 : 0) - sel.length / 100;
      if (score > bestScore) { best = { card: sel, share: Math.round(share * 100) / 100 }; bestScore = score; }
    }
    return best;
  }
  var learned = learnCard();

  // 3. Read the fields of each card.
  function nameLike(line) {
    if (line.length < 3 || line.length > 400) return false; // Amazon titles run long
    var hasPrice = PRICE_IN_TEXT_RE.test(line);
    PRICE_IN_TEXT_RE.lastIndex = 0;
    if (hasPrice) return false;
    if (NOISE_LINE_RE.test(line) || DISCOUNT_RE.test(line) || ETA_RE.test(line) && line.length < 14) return false;
    if (QTY_RE.test(line) && line.replace(QTY_ALL_RE, "").replace(/[^a-z]/gi, "").length < 3) return false;
    return !/^[\d.,\s()★☆%]+$/.test(line); // ratings, counts
  }

  function linkOf(card) {
    if (card.tagName === "A") return card.href;
    var anchor = card.querySelector("a[href]") || (card.closest && card.closest("a[href]"));
    return anchor ? anchor.href : "";
  }

  function slugOf(s) {
    return s.toLowerCase().replace(/[^a-z0-9]+/g, "-").replace(/^-|-$/g, "");
  }

  // A short label such as a brand: a few words at most.
  function labelLike(line) {
    return line.length <= 24 && line.split(/\s+/).length <= 3;
  }

  // The name is the most prominent text in the card: largest type, then boldest, then longest.
  // Instamart, for one, puts a longer description under the name in smaller type. Zepto puts a
  // short bold brand over the name in the same size on some cards ("Shimmers" over "Christmas
  // Tree Gift Box"); the name is then the brand followed by that longer line.
  function pickName(card, lines) {
    var best = "", bestScore = null, els = [], candidates = [];
    var walker = document.createTreeWalker(card, NodeFilter.SHOW_TEXT);
    while (walker.nextNode()) {
      var el = walker.currentNode.parentElement;
      if (!el || els.indexOf(el) >= 0 || !walker.currentNode.textContent.trim()) continue;
      els.push(el);
      var line = text(el);
      if (line.indexOf("\n") >= 0 || !nameLike(line) || !visible(el)) continue;
      var cs = getComputedStyle(el);
      var score = [Math.round((parseFloat(cs.fontSize) || 0) * 2), parseInt(cs.fontWeight, 10) || 400, line.length];
      candidates.push({ line: line, score: score });
      if (!bestScore || score[0] > bestScore[0] ||
          score[0] === bestScore[0] && (score[1] > bestScore[1] || score[1] === bestScore[1] && score[2] > bestScore[2])) {
        best = line;
        bestScore = score;
      }
    }
    if (best && labelLike(best)) {
      var under = "";
      for (var k = 0; k < candidates.length; k++) {
        var c = candidates[k];
        if (c.score[0] === bestScore[0] && c.score[1] < bestScore[1] && !labelLike(c.line) && c.line.length > under.length) {
          under = c.line;
        }
      }
      // Flipkart puts the brand in bigger type over the name ("boAt" over "Airdopes 141 Gen 2,
      // ..."). The product's link, "boat-airdopes-141-gen-2-...", shows the two belong together.
      if (!under) {
        var slug = linkOf(card).toLowerCase();
        for (var s = 0; s < candidates.length && slug; s++) {
          var cl = candidates[s].line;
          if (labelLike(cl)) continue;
          var start = slugOf(best + " " + cl.split(/\s+/).slice(0, 2).join(" "));
          if (start.length > 6 && slug.indexOf(start) >= 0) { under = cl; break; }
        }
      }
      if (under) return under.toLowerCase().indexOf(best.toLowerCase()) >= 0 ? under : best + " " + under;
    }
    if (best) return best;
    for (var j = 0; j < lines.length; j++) {
      var l = lines[j].trim();
      if (nameLike(l) && l.length > best.length) best = l;
    }
    return best;
  }

  // A name cut short on the page ("Winston Nut Groomer 1.0 Lite Rechargeable Waterproof Bo...",
  // Flipkart's desktop grid) is whole in the link's title or the photo's alt text: use that when
  // it starts with what the page shows.
  function fullName(card, name) {
    if (!/(\.\.\.|…)$/.test(name)) return name;
    var shown = name.replace(/\s*(\.\.\.|…)$/, "").replace(/\s+/g, " ").toLowerCase();
    if (shown.length < 8) return name;
    var holders = card.querySelectorAll("[title], img[alt]");
    var own = card.matches && card.matches("[title]") ? [card] : [];
    var all = own.concat(Array.prototype.slice.call(holders));
    for (var i = 0; i < all.length; i++) {
      var full = (all[i].getAttribute("title") || all[i].getAttribute("alt") || "").replace(/\s+/g, " ").trim();
      if (full.length > shown.length && full.toLowerCase().indexOf(shown) === 0) return full;
    }
    return name;
  }

  // Pack size: a separate size line beats a size inside the name ("25 g High Protein Milk"),
  // and grams or millilitres beat a bare "1 pack" or "1 pc".
  // A line that is only a size ("1 ltr", "1 pack (500 ml)") beats one inside a description.
  function pickQuantity(lines, name) {
    var best = null, bestRank = 0;
    for (var j = 0; j < lines.length; j++) {
      var line = lines[j].trim();
      if (line === name || line.length > 40 || !QTY_RE.test(line)) continue;
      var sizeOnly = line.replace(QTY_ALL_RE, "").replace(/[^a-z]/gi, "").length <= 6;
      var rank = (sizeOnly ? 2 : 0) + (WEIGHT_VOLUME_RE.test(line) ? 1 : 0);
      if (rank > bestRank) { best = line; bestRank = rank; }
    }
    if (best) return best;
    var inName = name.match(QTY_RE);
    return inName ? inName[0] : null;
  }

  var products = [];
  for (var q = 0; q < cards.length && products.length < MAX_PRODUCTS; q++) {
    var cd = cards[q].card;
    if (!(cards[q].price.value > 0)) continue;
    var body = text(cd);
    var lines = body.split(/\n+/);
    // A labelled card says its own name, list price and size.
    var name = cards[q].name || fullName(cd, pickName(cd, lines));
    if (!name) {
      var img = cd.querySelector("img[alt]");
      if (img && img.alt && img.alt.length > 3) name = img.alt.trim();
    }
    if (!name || NOT_A_PRODUCT_RE.test(name)) continue;

    var mrp = cards[q].mrp || null;
    for (var r = 0; !mrp && r < priceEls.length; r++) {
      var o = priceEls[r];
      if (o.struck && cd.contains(o.el) && o.value > cards[q].price.value) { mrp = o.text; break; }
    }

    var canAdd = false;
    var buttons = cd.querySelectorAll("button, [role=button], div, span");
    for (var b = 0; b < buttons.length && b < 200; b++) {
      var bt = (buttons[b].textContent || "").trim();
      if (bt.length <= 14 && ADD_RE.test(bt)) { canAdd = true; break; }
    }
    // Icon-only add buttons (e.g. a "+") usually carry an accessible label.
    if (!canAdd && cd.querySelector('[aria-label*="add" i], [data-testid*="add" i]')) canAdd = true;

    var link = linkOf(cd) || null;

    // The product photo: the card's biggest picture with a real address (lazy ones keep it in data-src).
    var image = null, imageArea = 0;
    var imgs = cd.querySelectorAll("img");
    for (var g = 0; g < imgs.length && g < 12; g++) {
      var im = imgs[g];
      var src = im.currentSrc || im.src || im.getAttribute("data-src") || "";
      if (!/^https:\/\//.test(src)) continue;
      var box = im.getBoundingClientRect();
      var area = Math.max(box.width * box.height, 1);
      if (area > imageArea) { image = src; imageArea = area; }
    }

    var qty = cards[q].size || pickQuantity(lines, name);
    // The card's other words, for choosing between products: rating and reviews, badges,
    // pack details. Not the name, prices or buttons.
    var infoParts = [];
    for (var li = 0; li < lines.length && infoParts.join(" · ").length < 200; li++) {
      var ln = lines[li].trim();
      if (!ln || ln.length > 120 || name.indexOf(ln) >= 0 || NOISE_LINE_RE.test(ln) || /^[₹]|^rs\.?\s/i.test(ln)) continue;
      // The name cut short ("... Aged 2 Year..."), when the whole name came from a title.
      var cut = ln.replace(/\s*(\.\.\.|…)$/, "");
      if (cut !== ln && name.toLowerCase().indexOf(cut.toLowerCase()) === 0) continue;
      if (infoParts.indexOf(ln) < 0) infoParts.push(ln);
    }
    var info = infoParts.join(" · ").slice(0, 200) || null;
    var disc = body.match(DISCOUNT_RE);
    var eta = body.match(ETA_RE);
    var rect = cd.getBoundingClientRect ? cd.getBoundingClientRect() : { top: 0 };

    if (cards[q].fromHint) viaHint++;
    products.push({
      name: name.slice(0, 400),
      priceText: cards[q].price.text,
      mrpText: mrp,
      discountText: disc ? disc[0] : null,
      quantityText: qty,
      etaText: eta ? eta[0] : null,
      inStock: !OOS_RE.test(body),
      canAdd: canAdd,
      link: link,
      image: image,
      info: info,
      top: Math.round(rect.top + (window.scrollY || 0))
    });
  }

  // Page order: top to bottom, as the user sees it.
  products.sort(function (x, y) { return x.top - y.top; });

  // No prices but a login prompt usually means the site wants the user to sign in first.
  // No products but an address picker means the site wants a delivery address; that page often
  // mentions logging in too ("Login to see saved addresses"), so check it first.
  var head = text(document.body).slice(0, 4000);
  var needsLocation = products.length === 0 &&
    (LOCATION_WALL_RE.test(head) || /hyperlocal-preview-page/.test(location.pathname));
  var needsLogin = products.length === 0 && !needsLocation && LOGIN_RE.test(head);

  // For a report when a page can't be read: the tags and classes around the first few prices,
  // never their text, so whoever fixes the reader can see how the page is built now.
  function shape(el) {
    var parts = [];
    for (var e = el, d = 0; e && e !== document.body && d < 7; e = e.parentElement, d++) {
      var cls = typeof e.className === "string" ? e.className.trim().split(/\s+/).slice(0, 2).map(function (c) { return c.slice(0, 24); }) : [];
      var mark = e.getAttribute("data-testid") ? "[testid]" : (e.getAttribute("role") ? "[role=" + e.getAttribute("role") + "]" : "");
      parts.push(e.tagName.toLowerCase() + (cls.length && cls[0] ? "." + cls.join(".") : "") + mark);
    }
    return parts.join(" < ");
  }
  // How much text the page holds at all: next to nothing means it didn't draw. Script and style
  // text doesn't count (Zepto carries hundreds of kilobytes of page data in script tags), and
  // innerText won't do either: a pane off screen draws little, so it reports next to nothing.
  function pageTextLength() {
    if (!document.body) return 0;
    var n = 0, w = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
    while (w.nextNode() && n < 100000) {
      var parent = w.currentNode.parentElement;
      if (parent && /^(SCRIPT|STYLE|NOSCRIPT|TEMPLATE)$/.test(parent.tagName)) continue;
      n += w.currentNode.textContent.trim().length;
    }
    return n;
  }

  var probe = [];
  for (var pi = 0; pi < priceEls.length && probe.length < 3; pi++) {
    if (!priceEls[pi].struck) probe.push(shape(priceEls[pi].el));
  }

  return JSON.stringify({
    url: location.href,
    title: document.title,
    products: products,
    scannedPrices: priceEls.length,
    textLength: pageTextLength(),
    probe: probe,
    // The card selector learned from this read, and how many cards came from the one given.
    learned: learned,
    learnInfo: learnInfo,
    viaHint: viaHint,
    needsLogin: needsLogin,
    needsLocation: needsLocation,
    // Product cards marked with an id. Flipkart's desktop results mark every card (data-id);
    // its phone site, which it sometimes sends to a desktop browser too, marks none.
    idCards: document.querySelectorAll("[data-id]").length
  });
})();
