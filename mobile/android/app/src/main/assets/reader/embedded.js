// Geometry only: the native bridge validates the document token and bounds the height.
(function () {
  var main = document.querySelector('main');
  var marker = document.querySelector('meta[name="pebrel-document"]');
  if (!main || !marker) return;
  var token = marker.content;
  window.pebrelReportSize = function () {
    if (window.PebrelGeometry) {
      PebrelGeometry.report(token, Math.ceil(main.getBoundingClientRect().height));
    }
  };
  if (window.ResizeObserver) {
    var observer = new ResizeObserver(window.pebrelReportSize);
    observer.observe(main);
  }
  window.addEventListener('resize', window.pebrelReportSize);
  if (document.fonts) document.fonts.ready.then(window.pebrelReportSize);
  window.pebrelReportSize();
})();
