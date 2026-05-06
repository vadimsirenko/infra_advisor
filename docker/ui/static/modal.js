/**
 * Единый слой модальных окон и боковых панелей с затемнением фона.
 *
 * Регистрирует Alpine.store('appModal'): при любом открытом слое на <html>
 * вешается класс app-modal-open — см. app.css (блокировка кликов по .layout).
 *
 * Подключать в <head> с defer ДО alpine.min.js.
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
    });
  });
})();
