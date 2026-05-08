-- Блокировки даунсайза (gate, неполные данные) и пояснения нужны в UI после чтения снапшота,
-- иначе список рекомендаций слева и расчёт sizing справа визуально расходятся.

ALTER TABLE analysis_recommendation
    ADD COLUMN blocked_by JSONB,
    ADD COLUMN notes TEXT;
