// Builds the same iframe the embed code contains, from an assistant URL (?assistant=… or the setup form).
(function () {
  'use strict';

  var widget = document.getElementById('widget');
  var setup = document.getElementById('setup');
  var form = document.getElementById('setup-form');
  var input = document.getElementById('assistant-url');
  var errorEl = document.getElementById('setup-error');

  function showError(message) {
    errorEl.textContent = message;
    errorEl.hidden = false;
  }

  function embed(value) {
    var url;
    try {
      url = new URL(value.trim(), location.href);
    } catch (e) {
      showError('That is not a valid URL.');
      return false;
    }
    if (!/^https?:$/.test(url.protocol) || !/^\/a\/[A-Za-z0-9_-]{43}\/?$/.test(url.pathname)) {
      showError('Use the assistant URL from the dashboard; it looks like http://localhost:8080/a/…');
      return false;
    }
    var iframe = document.createElement('iframe');
    iframe.src = url.href;
    iframe.title = 'Assistant';
    iframe.width = '380';
    iframe.height = '560';
    iframe.style.border = '0';
    widget.replaceChildren(iframe);
    setup.hidden = true;
    return true;
  }

  form.addEventListener('submit', function (event) {
    event.preventDefault();
    errorEl.hidden = true;
    embed(input.value);
  });

  var fromQuery = new URLSearchParams(location.search).get('assistant');
  if (fromQuery) {
    input.value = fromQuery;
    embed(fromQuery);
  }
})();
