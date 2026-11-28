/*
 * Runs on a product's own page and reads what helps choose it: the title, the rating and how
 * many people rated it, and the page's text from the title on: first its opening (price, key
 * facts), then each section that describes the product ("About this item", "Highlights",
 * "Description", "Specifications", "Product details"). Plain text, so it works on any site.
 *
 * Returns: JSON string {found, title, rating, ratings, text}
 */
(function () {
  function clean(s) { return (s || "").replace(/\s+/g, " ").trim(); }
  // The product's own heading: Amazon's #productTitle, else the first h1 that isn't a screen
  // reader's label ("Product summary presents key product information"), else the page title
  // without the site's name. Flipkart ends a long one with "...more".
  var heading = document.querySelector("#productTitle");
  if (!heading || !clean(heading.innerText)) {
    var h1s = document.querySelectorAll("h1");
    heading = null;
    for (var h = 0; h < h1s.length && !heading; h++) {
      var ht = clean(h1s[h].innerText);
      if (ht && !/^product summary|^search results|^results/i.test(ht)) heading = h1s[h];
    }
  }
  var og = document.querySelector('meta[property="og:title"]');
  var title = (clean(heading && heading.innerText) || clean(og && og.content) || clean(document.title).split(/ : | \| /)[0])
    .replace(/\s*(\.\.\.|…)\s*more$/i, "");
  var page = clean(document.body ? document.body.innerText : "");

  // Amazon: "4.3 out of 5 stars", "7,912 ratings". Flipkart: "4.1 ★ 5,928 Ratings & 300 Reviews"
  // or "4.1 | 5.9K+".
  var rating = null, ratings = null, m;
  if ((m = /(\d(?:\.\d)?) out of 5 stars/i.exec(page))) rating = m[1];
  if ((m = /([\d,.]+K?\+?) (?:global )?ratings/i.exec(page))) ratings = m[1];
  else if ((m = /out of 5 stars \(([\d,.]+K?\+?)\)/i.exec(page))) ratings = m[1];
  if (!rating && (m = /(\d\.\d) ?★? ?([\d,.]+K?\+?) Ratings/i.exec(page))) { rating = m[1]; ratings = m[2]; }
  if (!rating && (m = /\b(\d\.\d) \| ([\d,.]+K?\+?)\b/.exec(page))) { rating = m[1]; ratings = m[2]; }

  // From the title on: menus and banners above it say nothing about the product.
  var start = title ? page.indexOf(title.slice(0, 40)) : -1;
  var text = start > 0 ? page.slice(start) : page;
  var parts = [text.slice(0, 900)];
  var SECTION_RE = /(About this item|Highlights|Key Features|Product Description|Description|Specifications|Product details|Product information|Technical Details)/g;
  var taken = 900;
  var s;
  while ((s = SECTION_RE.exec(text)) && taken < 4200) {
    if (s.index < taken) continue;
    var part = text.slice(s.index, s.index + 1100);
    parts.push(part);
    taken = s.index + part.length;
    SECTION_RE.lastIndex = taken;
  }
  return JSON.stringify({
    found: !!title,
    title: title.slice(0, 300),
    rating: rating,
    ratings: ratings,
    text: parts.join(" … ").slice(0, 4500)
  });
})();
