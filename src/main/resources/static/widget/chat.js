// Visitor chat (FR-12, FR-13). Plain JS, no dependencies.
// Security: every server-provided string is rendered with textContent, never as HTML (docs/08-security.md).
(function () {
  'use strict';

  var MAX_QUESTION = 1000;
  var token = decodeURIComponent(location.pathname.replace(/\/+$/, '').split('/').pop() || '');

  var titleEl = document.getElementById('chat-title');
  var messagesEl = document.getElementById('messages');
  var formEl = document.getElementById('form');
  var questionEl = document.getElementById('question');
  var sendEl = document.getElementById('send');
  var counterEl = document.getElementById('counter');

  var busy = false;
  var linkValid = false;
  var sessionId = getSessionId();

  function getSessionId() {
    var key = 'decisiondesk.chat.session';
    try {
      var existing = sessionStorage.getItem(key);
      if (existing) return existing;
      var id = window.crypto && crypto.randomUUID ? crypto.randomUUID() : String(Date.now()) + Math.random();
      sessionStorage.setItem(key, id);
      return id;
    } catch (e) {
      return String(Date.now()); // storage blocked inside some third-party iframes
    }
  }

  function scrollToBottom() {
    messagesEl.scrollTop = messagesEl.scrollHeight;
  }

  function addMessage(text, kind) {
    var el = document.createElement('div');
    el.className = 'msg msg-' + kind;
    el.textContent = text;
    messagesEl.appendChild(el);
    scrollToBottom();
    return el;
  }

  function addReferences(messageEl, references) {
    if (!references || !references.length) return;
    var box = document.createElement('div');
    box.className = 'refs';
    box.appendChild(document.createTextNode('Sources:'));
    var list = document.createElement('ul');
    references.forEach(function (ref) {
      var item = document.createElement('li');
      item.textContent = ref.document + ' — Page ' + ref.page;
      list.appendChild(item);
    });
    box.appendChild(list);
    messageEl.appendChild(box);
    scrollToBottom();
  }

  // Only present when the assistant's demo mode is on (server-side gate; see AskService.withTrace).
  function addTrace(messageEl, trace) {
    if (!trace) return;
    var details = document.createElement('details');
    details.className = 'trace';
    var summary = document.createElement('summary');
    summary.textContent = 'Decision trace (' + trace.path + ')';
    details.appendChild(summary);

    var body = document.createElement('div');
    body.className = 'trace-body';

    if (trace.questionType) {
      body.appendChild(traceLine('Question type: ' + trace.questionType));
    }
    (trace.decisions || []).forEach(function (step) {
      var line = step.key + ': ' + step.status + (step.value ? ' ' + step.value : '')
        + ' (confidence ' + step.confidence + ', via ' + step.adapter + ')';
      body.appendChild(traceLine(line));
    });
    if (trace.verdict) {
      body.appendChild(traceLine('Verdict: ' + trace.verdict));
    }
    (trace.reasons || []).forEach(function (reason) {
      body.appendChild(traceLine(reason));
    });

    details.appendChild(body);
    messageEl.appendChild(details);
    scrollToBottom();
  }

  function traceLine(text) {
    var line = document.createElement('div');
    line.textContent = text;
    return line;
  }

  function addTyping() {
    var el = document.createElement('div');
    el.className = 'msg msg-bot';
    el.setAttribute('aria-label', 'Assistant is typing');
    var dots = document.createElement('span');
    dots.className = 'typing';
    for (var i = 0; i < 3; i++) dots.appendChild(document.createElement('span'));
    el.appendChild(dots);
    messagesEl.appendChild(el);
    scrollToBottom();
    return el;
  }

  function setEnabled(enabled) {
    questionEl.disabled = !enabled;
    sendEl.disabled = !enabled || !questionEl.value.trim();
  }

  function readJson(response) {
    return response.json().catch(function () {
      return null;
    });
  }

  function errorText(status, problem) {
    if (status === 0) return 'Cannot reach the assistant. Check your connection and try again.';
    if (problem && problem.code && problem.code !== 'NOT_FOUND' && problem.detail) return problem.detail;
    if (status === 429) return 'Too many questions at once. Please wait a moment and try again.';
    return 'The assistant is temporarily unavailable. Please try again.';
  }

  function invalidLink() {
    linkValid = false;
    titleEl.textContent = 'Assistant unavailable';
    addMessage('This assistant link is no longer valid.', 'error');
    setEnabled(false);
  }

  function loadAssistant() {
    if (!/^[A-Za-z0-9_-]{43}$/.test(token)) {
      invalidLink();
      return;
    }
    fetch('/api/public/assistant/' + encodeURIComponent(token), { headers: { Accept: 'application/json' } })
      .then(function (response) {
        return readJson(response).then(function (data) {
          if (response.status === 401) {
            invalidLink();
            return;
          }
          if (!response.ok || !data) {
            addMessage(errorText(response.status, data), 'error');
            return;
          }
          linkValid = true;
          titleEl.textContent = data.displayName;
          document.title = data.displayName;
          addMessage(data.welcomeMessage, 'bot');
          setEnabled(true);
          questionEl.focus();
        });
      })
      .catch(function () {
        addMessage(errorText(0), 'error');
      });
  }

  function ask(question) {
    busy = true;
    setEnabled(false);
    addMessage(question, 'user');
    var typing = addTyping();

    fetch('/api/ask', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
      body: JSON.stringify({ assistantToken: token, question: question, sessionId: sessionId, includeTrace: true }),
    })
      .then(function (response) {
        return readJson(response).then(function (data) {
          typing.remove();
          if (response.status === 401 && data && data.code === 'ASSISTANT_TOKEN_INVALID') {
            invalidLink();
            return;
          }
          if (!response.ok || !data) {
            addMessage(errorText(response.status, data), 'error');
            return;
          }
          var unanswered = data.outcome === 'UNANSWERED';
          var el = addMessage(data.answer || "I couldn't find this in the knowledge base.", unanswered ? 'bot msg-unanswered' : 'bot');
          addReferences(el, data.references);
          addTrace(el, data.trace);
        });
      })
      .catch(function () {
        typing.remove();
        addMessage(errorText(0), 'error');
      })
      .then(function () {
        busy = false;
        if (linkValid) {
          setEnabled(true);
          questionEl.focus();
        }
      });
  }

  function updateCounter() {
    var length = questionEl.value.length;
    counterEl.textContent = length > MAX_QUESTION * 0.8 ? length + ' / ' + MAX_QUESTION : '';
  }

  function autoGrow() {
    questionEl.style.height = 'auto';
    questionEl.style.height = Math.min(questionEl.scrollHeight, 120) + 'px';
  }

  questionEl.addEventListener('input', function () {
    sendEl.disabled = busy || !linkValid || !questionEl.value.trim();
    updateCounter();
    autoGrow();
  });

  questionEl.addEventListener('keydown', function (event) {
    if (event.key === 'Enter' && !event.shiftKey) {
      event.preventDefault();
      formEl.requestSubmit ? formEl.requestSubmit() : formEl.dispatchEvent(new Event('submit', { cancelable: true }));
    }
  });

  formEl.addEventListener('submit', function (event) {
    event.preventDefault();
    if (busy || !linkValid) return;
    var question = questionEl.value.trim();
    if (!question) {
      addMessage('Please type a question.', 'error');
      return;
    }
    if (question.length > MAX_QUESTION) {
      addMessage('Please keep questions under 1,000 characters.', 'error');
      return;
    }
    questionEl.value = '';
    updateCounter();
    autoGrow();
    ask(question);
  });

  loadAssistant();
})();
