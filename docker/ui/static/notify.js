/**
 * Тосты и модальное окно «Сообщение» — замена alert().
 * Подключать после confirm.js, до alpine.min.js (defer).
 * Затемнение страницы: modal.js → appModal.sync при открытии длинного сообщения.
 */
(function () {
  document.addEventListener('alpine:init', () => {
    Alpine.store('appNotify', {
      /** @type {{ id: number, message: string, variant: string }[]} */
      toasts: [],
      _seq: 0,

      alertOpen: false,
      alertTitle: 'Сообщение',
      alertMessage: '',

      /**
       * Короткое уведомление.
       * @param {string} message
       * @param {{ variant?: 'info'|'success'|'warn'|'error', durationMs?: number }} [opts]
       */
      toast(message, opts) {
        const o = opts || {};
        const id = ++this._seq;
        const variant = o.variant || 'info';
        let durationMs = o.durationMs;
        if (durationMs == null) {
          if (variant === 'error') durationMs = 9000;
          else if (variant === 'warn') durationMs = 6500;
          else durationMs = 5000;
        }
        this.toasts.push({ id, message: String(message ?? ''), variant });
        if (durationMs > 0) {
          setTimeout(() => this.dismissToast(id), durationMs);
        }
        return id;
      },

      dismissToast(id) {
        this.toasts = this.toasts.filter((t) => t.id !== id);
      },

      /** Длинный или многострочный текст (импорт CSV, JSON в буфер и т.п.). */
      openAlertModal(title, message) {
        this.alertTitle = title || 'Сообщение';
        this.alertMessage = String(message ?? '');
        this.alertOpen = true;
      },

      closeAlertModal() {
        this.alertOpen = false;
        this.alertMessage = '';
      },
    });
  });
})();
