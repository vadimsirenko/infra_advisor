/**
 * Единый слой модальных окон и боковых панелей с затемнением фона.
 *
 * Регистрирует Alpine.store('appModal'): при любом открытом слое на <html>
 * вешается класс app-modal-open — см. app.css (блокировка кликов по .layout).
 *
 * Подключать в <head> с defer ДО alpine.min.js.
 *
 * Как выбирать тип диалога (для новых экранов):
 * — Только вопрос да/нет без полей → appConfirmAsk() + блок #app-confirm-ui в index.html.
 * — Форма (даты, чекбоксы, ввод текста) → своя разметка .app-modal-backdrop + x-effect sync(уникальный ключ).
 * — Длинный текст / много строк (ошибки импорта, JSON) → appNotifyAlert() (прокрутка в pre).
 * — Короткое уведомление без блокировки экрана → appToast().
 */
(function () {
  document.addEventListener('alpine:init', () => {
    Alpine.store('appModal', {
      /** @type {Set<string>} */
      _locks: new Set(),

      get active() {
        return this._locks.size > 0;
      },

      /**
       * Синхронизация с булевым флагом (удобно из x-effect).
       * @param {string} key уникальный ключ слоя (например 'rm-export')
       * @param {boolean} open
       */
      sync(key, open) {
        if (open) {
          this._locks.add(key);
        } else {
          this._locks.delete(key);
        }
        document.documentElement.classList.toggle('app-modal-open', this._locks.size > 0);
      },

      /**
       * Ловушка фокуса Tab/Shift+Tab внутри панели модалки (§7.8 SPECIFICATION).
       * Вешать на корень .app-modal-panel: @keydown.tab="...trapTab($event, $el)".
       * @param {KeyboardEvent} ev
       * @param {HTMLElement} panelEl
       */
      trapTab(ev, panelEl) {
        if (!ev || !panelEl || ev.key !== 'Tab') return;
        const sel =
          'button:not([disabled]), [href], input:not([disabled]):not([type="hidden"]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])';
        const nodes = Array.from(panelEl.querySelectorAll(sel)).filter((el) => {
          if (el.hasAttribute('disabled')) return false;
          const r = el.getBoundingClientRect();
          return r.width > 0 && r.height > 0;
        });
        if (nodes.length === 0) return;
        const first = nodes[0];
        const last = nodes[nodes.length - 1];
        const act = document.activeElement;
        if (ev.shiftKey) {
          if (act === first || !panelEl.contains(act)) {
            ev.preventDefault();
            last.focus();
          }
        } else if (act === last || !panelEl.contains(act)) {
          ev.preventDefault();
          first.focus();
        }
      },
    });
  });
})();
