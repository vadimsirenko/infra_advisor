-- Продукт × окружение, кластеры OKD и виртуальные машины (ссылки на product_environment).

CREATE TABLE product_environment (
  id SERIAL PRIMARY KEY,
  product_id INTEGER NOT NULL REFERENCES product (id) ON DELETE CASCADE,
  environment_id INTEGER NOT NULL REFERENCES environment (id) ON DELETE CASCADE,
  keycloak_realm VARCHAR(512),
  okd_namespace_alias VARCHAR(512),
  CONSTRAINT uq_product_environment UNIQUE (product_id, environment_id)
);

CREATE TABLE okd (
  id SERIAL PRIMARY KEY,
  product_environment_id INTEGER NOT NULL UNIQUE
    REFERENCES product_environment (id) ON DELETE CASCADE,
  namespace VARCHAR(512) NOT NULL
);

CREATE TABLE virtual_machine (
  id SERIAL PRIMARY KEY,
  product_environment_id INTEGER NOT NULL
    REFERENCES product_environment (id) ON DELETE CASCADE,
  host_name VARCHAR(512),
  ip VARCHAR(512)
);
