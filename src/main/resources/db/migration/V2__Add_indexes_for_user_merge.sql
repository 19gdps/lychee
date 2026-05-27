CREATE INDEX level_actions_by_user_idx ON level_actions(user_id);
CREATE INDEX comment_actions_by_user_idx ON comment_actions(user_id);
CREATE INDEX actions_type_by_user_idx ON actions(by_user);

DROP INDEX user_stat_gains_user_idx;
CREATE INDEX user_stat_gains_user_idx ON user_stat_gains(user_id);

CREATE INDEX levels_by_user_idx ON levels(author_id);
