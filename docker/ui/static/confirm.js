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
          this.title = opts.title || 'Подтверждение';
          this.message = opts.message || '';
          this.confirmLabel = opts.confirmLabel || 'OK';
          this.cancelLabel = opts.cancelLabel || 'Отмена';
          this.variant = opts.variant === 'danger' ? 'danger' : 'default';
          this._resolver = resolve;
          this.open = true;
        });
      },

      /** Подтвердить выбор (не называем «confirm», чтобы не путать с window.confirm). */
      accept() {
        const r = this._resolver;
        this._resolver = null;
        this.open = false;
        if (r) r(true);
      },

      cancel() {
        const r = this._resolver;
        this._resolver = null;
        this.open = false;
        if (r) r(false);
      },
    });
  });
})();
