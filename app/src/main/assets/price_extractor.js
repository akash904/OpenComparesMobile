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
  var LOCATION_WALL_RE = /select (a |your )?delivery (address|location)|use my current location|enter (your )?(delivery )?(pincode|location|address)/i;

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

  // 2. Grow each selling price into the largest ancestor that still holds just one product.
  var cards = [];
  var seen = [];
  for (var p = 0; p < priceEls.length; p++) {
    var pe = priceEls[p];
    if (pe.struck) continue;
    var card = null;
    if (marked) {
      card = pe.el.closest(MARKED_CARD);
      if (!card) continue;
      // A card offering Amazon Now as well: the normal delivery price, after "One-time purchase".
      var oneTime = seen.indexOf(card) < 0 && /\bone-time purchase\b/i.test(text(card)) ? normalPrice(card) : null;
      if (oneTime) pe = oneTime;
    } else {
      for (var a = pe.el.parentElement, depth = 0; a && a !== document.body && depth < 10; a = a.parentElement, depth++) {
        if (sellingPricesIn(a) > 1) break;
        card = a;
      }
    }
    if (!card || seen.indexOf(card) >= 0) continue;
    // A card needs some descriptive text besides prices.
    var raw = text(card);
    if (raw.replace(PRICE_IN_TEXT_RE, "").replace(/[^a-z]/gi, "").length < 4) continue;
    seen.push(card);
    cards.push({ card: card, price: pe });
  }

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
    var name = fullName(cd, pickName(cd, lines));
    if (!name) {
      var img = cd.querySelector("img[alt]");
      if (img && img.alt && img.alt.length > 3) name = img.alt.trim();
    }
    if (!name || NOT_A_PRODUCT_RE.test(name)) continue;

    var mrp = null;
    for (var r = 0; r < priceEls.length; r++) {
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

    var qty = pickQuantity(lines, name);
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
  var probe = [];
  for (var pi = 0; pi < priceEls.length && probe.length < 3; pi++) {
    if (!priceEls[pi].struck) probe.push(shape(priceEls[pi].el));
  }

  return JSON.stringify({
    url: location.href,
    title: document.title,
    products: products,
    scannedPrices: priceEls.length,
    // How much the page shows at all: next to nothing means it didn't draw. Visible text only:
    // some sites (Zepto) carry hundreds of kilobytes of page data in script tags.
    textLength: document.body ? (document.body.innerText || "").replace(/\s+/g, " ").length : 0,
    probe: probe,
    needsLogin: needsLogin,
    needsLocation: needsLocation,
    // Product cards marked with an id. Flipkart's desktop results mark every card (data-id);
    // its phone site, which it sometimes sends to a desktop browser too, marks none.
    idCards: document.querySelectorAll("[data-id]").length
  });
})();
