###############################################################################
# Stage 1 — Получаем вендорные JS из npm (без сборки проекта)
###############################################################################
FROM node:22-alpine AS vendor

WORKDIR /vendor
# В корпоративной сети иногда нужен обход SSL-инспекции, но по умолчанию так делать нельзя.
# Если очень надо: передайте build-arg NPM_STRICT_SSL=false.
ARG NPM_STRICT_SSL=true
RUN if [ "$NPM_STRICT_SSL" = "false" ]; then npm config set strict-ssl false; fi
RUN npm install --no-save alpinejs@3 chart.js@4 xlsx@0.18.5

###############################################################################
# Stage 2 — Nginx со статическими файлами
###############################################################################
FROM nginx:1.27-alpine

# Вендоры
COPY --from=vendor /vendor/node_modules/alpinejs/dist/cdn.min.js         /usr/share/nginx/html/vendor/alpine.min.js
COPY --from=vendor /vendor/node_modules/chart.js/dist/chart.umd.min.js  /usr/share/nginx/html/vendor/chart.min.js
COPY --from=vendor /vendor/node_modules/xlsx/dist/xlsx.full.min.js       /usr/share/nginx/html/vendor/xlsx.full.min.js

# Статика приложения (ARG для инвалидации кэша при изменении файлов)
ARG STATIC_HASH=dev
COPY docker/ui/static/ /usr/share/nginx/html/

# Конфигурация nginx
COPY docker/ui/nginx.conf /etc/nginx/conf.d/default.conf

EXPOSE 80
