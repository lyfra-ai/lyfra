-- Every smart-scale metric per reading (Xiaomi / Zepp and similar scales).
ALTER TABLE body_log ADD COLUMN bmi REAL;
ALTER TABLE body_log ADD COLUMN visceral_fat REAL;
ALTER TABLE body_log ADD COLUMN muscle_kg REAL;
ALTER TABLE body_log ADD COLUMN water_pct REAL;
ALTER TABLE body_log ADD COLUMN bone_kg REAL;
ALTER TABLE body_log ADD COLUMN protein_pct REAL;
ALTER TABLE body_log ADD COLUMN bmr_kcal REAL;
ALTER TABLE body_log ADD COLUMN body_age REAL;
ALTER TABLE body_log ADD COLUMN body_score REAL;
ALTER TABLE body_log ADD COLUMN ideal_weight_kg REAL;
