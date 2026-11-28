// Finds a product photo the page shows, by the photo's address, scrolls it into view and says
// where it is now, in CSS pixels of the viewport. The app then crops that part of the pane's own
// picture: it never fetches the photo itself. Sites serve one photo at several sizes from paths
// that differ only in a size part, so photos are matched on their file name too.
(function (args) {
  function parts(u) {
    try {
      var url = new URL(u, location.href);
      var path = url.pathname;
      var slash = path.lastIndexOf("/");
      return { full: url.hostname + path, file: slash >= 0 ? path.slice(slash + 1) : path };
    } catch (e) {
      return null;
    }
  }
  var want = parts(args.src);
  if (!want) return JSON.stringify({ found: false, why: "bad address" });
  // A short name like "image.jpg" would match other photos.
  var byFile = want.file.length >= 12;

  function matches(u) {
    if (!u) return false;
    var p = parts(u);
    return !!p && (p.full === want.full || (byFile && p.file === want.file));
  }

  function sources(img) {
    var list = [img.currentSrc, img.src, img.getAttribute("data-src")];
    var set = img.getAttribute("srcset") || "";
    set.split(",").forEach(function (s) { list.push(s.trim().split(/\s+/)[0]); });
    return list;
  }

  var best = null;
  var bestArea = 0;
  function consider(el) {
    var r = el.getBoundingClientRect();
    var area = r.width * r.height;
    if (r.width >= 40 && r.height >= 40 && area > bestArea) {
      best = el;
      bestArea = area;
    }
  }
  document.querySelectorAll("img").forEach(function (img) {
    if (sources(img).some(matches)) consider(img);
  });
  if (!best) {
    // Some sites draw photos as a background.
    document.querySelectorAll("[style*='background-image']").forEach(function (el) {
      var m = /url\(["']?([^"')]+)["']?\)/.exec(el.style.backgroundImage || "");
      if (m && matches(m[1])) consider(el);
    });
  }
  if (!best) return JSON.stringify({ found: false, why: "no such photo on the page" });

  best.scrollIntoView({ block: "center", inline: "center", behavior: "instant" });
  var r = best.getBoundingClientRect();
  return JSON.stringify({
    found: true,
    x: r.left,
    y: r.top,
    w: r.width,
    h: r.height,
    vw: window.innerWidth,
    vh: window.innerHeight,
    complete: best.tagName !== "IMG" || (best.complete && best.naturalWidth > 0)
  });
})(__OC_ARGS__);
