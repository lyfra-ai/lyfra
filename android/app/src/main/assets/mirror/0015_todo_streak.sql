-- Habit streaks on repeating tasks: consecutive days / weeks done, the best run, and the last day it was done.
ALTER TABLE todo ADD COLUMN streak INTEGER NOT NULL DEFAULT 0;
ALTER TABLE todo ADD COLUMN best_streak INTEGER NOT NULL DEFAULT 0;
ALTER TABLE todo ADD COLUMN last_done TEXT;
