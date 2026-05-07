/**
 * Единое модальное подтверждение вместо window.confirm().
 *
 * Alpine.store('appConfirm').ask({ message, title?, confirmLabel?, cancelLabel?, variant? })
 * → Promise<boolean>. Подключается с defer ДО alpine.min.js (после modal.js).
 */
(function () {
  document.addEventListener('alpine:init', () => {
    Alpine.store('appConfirm', {
      open: false,
      title: 'Подтверждение',
      message: '',
      confirmLabel: 'OK',
      cancelLabel: 'Отмена',
      /** @type {'default'|'danger'} */
      variant: 'default',
      _resolver: null,
      /** Элемент, которому вернуть фокус после закрытия (доступность). */
      _returnFocus: null,

      _refocusOpener() {
        const el = this._returnFocus;
        this._returnFocus = null;
        if (el && typeof el.focus === 'function' && document.body.contains(el)) {
          try {
            el.focus();
          } catch (_) {
            /* ignore */
          }
        }
      },

      _focusPrimaryButton() {
        requestAnimationFrame(() => {
          requestAnimationFrame(() => {
            const dlg = document.querySelector('[aria-labelledby="app-confirm-title"]');
            const btn =
              dlg?.querySelector('.app-modal-panel button.btn-primary') ||
              dlg?.querySelector('.app-modal-panel button.btn-warn');
            btn?.focus?.();
          });
        });
      },

      /**
       * @param {{ title?: string, message: string, confirmLabel?: string, cancelLabel?: string, variant?: 'default'|'danger' }} opts
       */
      ask(opts = {}) {
        return new Promise((resolve) => {
          if (this._resolver) {
            try {
              this._resolver(false);
            } catch (_) {
              /* ignore */
            }
          }
          this._returnFocus = document.activeElement;
          this.title = opts.title || 'Подтверждение';
          this.message = opts.message || '';
          this.confirmLabel = opts.confirmLabel || 'OK';
          this.cancelLabel = opts.cancelLabel || 'Отмена';
          this.variant = opts.variant === 'danger' ? 'danger' : 'default';
          this._resolver = resolve;
          this.open = true;
          this._focusPrimaryButton();
        });
      },

      /** Подтвердить выбор (не называем «confirm», чтобы не путать с window.confirm). */
      accept() {
        const r = this._resolver;
        this._resolver = null;
        this.open = false;
        if (r) r(true);
        this._refocusOpener();
      },

      /**
       * Алиас для старых вызовов из разметки.
       * Важно: это не window.confirm, а действие "подтвердить" в нашем сторе.
       */
      confirm() {
        return this.accept();
      },

      cancel() {
        const r = this._resolver;
        this._resolver = null;
        this.open = false;
        if (r) r(false);
        this._refocusOpener();
      },
    });
  });
})();
