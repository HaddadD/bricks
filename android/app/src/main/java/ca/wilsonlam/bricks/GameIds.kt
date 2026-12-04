package ca.wilsonlam.bricks

import ca.wilsonlam.bricks.game.Achievement
import ca.wilsonlam.bricks.game.Leaderboard

/** Where each achievement and leaderboard lives in the resources. */
object GameIds {
    /** The games-ids.xml string holding the achievement's Play Games id. */
    fun of(achievement: Achievement): Int = when (achievement) {
        Achievement.SCORE_100 -> R.string.achievement_score_100
        Achievement.SCORE_500 -> R.string.achievement_score_500
        Achievement.SCORE_1000 -> R.string.achievement_score_1000
        Achievement.SCORE_2500 -> R.string.achievement_score_2500
        Achievement.SCORE_5000 -> R.string.achievement_score_5000
        Achievement.SCORE_10000 -> R.string.achievement_score_10000
        Achievement.SCORE_25000 -> R.string.achievement_score_25000
        Achievement.LINES_1 -> R.string.achievement_lines_1
        Achievement.LINES_50 -> R.string.achievement_lines_50
        Achievement.LINES_250 -> R.string.achievement_lines_250
        Achievement.LINES_1000 -> R.string.achievement_lines_1000
        Achievement.LINES_5000 -> R.string.achievement_lines_5000
        Achievement.GAME_LINES_50 -> R.string.achievement_game_lines_50
        Achievement.GAME_LINES_150 -> R.string.achievement_game_lines_150
        Achievement.DOUBLE -> R.string.achievement_combo_2
        Achievement.TRIPLE -> R.string.achievement_combo_3
        Achievement.QUAD -> R.string.achievement_combo_4
        Achievement.SPECTACULAR -> R.string.achievement_combo_5
        Achievement.CROSSROADS -> R.string.achievement_cross
        Achievement.CLEAN_SLATE -> R.string.achievement_clean_slate
        Achievement.CLOSE_CALL -> R.string.achievement_close_call
        Achievement.STREAK_5 -> R.string.achievement_streak_5
        Achievement.STREAK_10 -> R.string.achievement_streak_10
        Achievement.PIECES_1 -> R.string.achievement_pieces_1
        Achievement.PIECES_500 -> R.string.achievement_pieces_500
        Achievement.PIECES_5000 -> R.string.achievement_pieces_5000
        Achievement.FULL_SET -> R.string.achievement_full_set
        Achievement.GAMES_10 -> R.string.achievement_games_10
        Achievement.GAMES_50 -> R.string.achievement_games_50
        Achievement.GAMES_200 -> R.string.achievement_games_200
        Achievement.DAYS_7 -> R.string.achievement_days_7
        Achievement.DAYS_30 -> R.string.achievement_days_30
        Achievement.GIFTS_1 -> R.string.achievement_gifts_1
        Achievement.GIFTS_25 -> R.string.achievement_gifts_25
        Achievement.GIFTS_100 -> R.string.achievement_gifts_100
        Achievement.FULLY_STOCKED -> R.string.achievement_fully_stocked
        Achievement.HAMMER -> R.string.achievement_power_hammer
        Achievement.BOMB -> R.string.achievement_power_bomb
        Achievement.SHUFFLE -> R.string.achievement_power_shuffle
        Achievement.ROTATE -> R.string.achievement_power_rotate
        Achievement.UNDO -> R.string.achievement_power_undo
        Achievement.TOOLBOX -> R.string.achievement_toolbox
        Achievement.PURIST -> R.string.achievement_purist
        Achievement.LIGHT_SHOW -> R.string.achievement_light_show
    }

    /** The games-ids.xml string holding the leaderboard's Play Games id. */
    fun of(leaderboard: Leaderboard): Int = when (leaderboard) {
        Leaderboard.HIGH_SCORE -> R.string.leaderboard_high_score
        Leaderboard.GAME_LINES -> R.string.leaderboard_most_lines_in_a_game
        Leaderboard.BEST_MOVE -> R.string.leaderboard_biggest_move
        Leaderboard.LIFETIME_LINES -> R.string.leaderboard_lifetime_lines
    }

    /** The achievement's name, translated: the catalog strings shared with iOS. */
    fun title(achievement: Achievement): Int = when (achievement) {
        Achievement.SCORE_100 -> R.string.off_the_ground
        Achievement.SCORE_500 -> R.string.warming_up
        Achievement.SCORE_1000 -> R.string.party_time
        Achievement.SCORE_2500 -> R.string.high_roller
        Achievement.SCORE_5000 -> R.string.brick_star
        Achievement.SCORE_10000 -> R.string.five_digits
        Achievement.SCORE_25000 -> R.string.legend_of_the_grid
        Achievement.LINES_1 -> R.string.first_clear
        Achievement.LINES_50 -> R.string.tidy
        Achievement.LINES_250 -> R.string.neat_freak
        Achievement.LINES_1000 -> R.string.line_cleaner
        Achievement.LINES_5000 -> R.string.sweeper_supreme
        Achievement.GAME_LINES_50 -> R.string.long_haul
        Achievement.GAME_LINES_150 -> R.string.marathon
        Achievement.DOUBLE -> R.string.double_815815
        Achievement.TRIPLE -> R.string.triple
        Achievement.QUAD -> R.string.quad
        Achievement.SPECTACULAR -> R.string.spectacular
        Achievement.CROSSROADS -> R.string.crossroads
        Achievement.CLEAN_SLATE -> R.string.clean_slate
        Achievement.CLOSE_CALL -> R.string.close_call
        Achievement.STREAK_5 -> R.string.on_a_roll
        Achievement.STREAK_10 -> R.string.unstoppable
        Achievement.PIECES_1 -> R.string.first_brick
        Achievement.PIECES_500 -> R.string.builder
        Achievement.PIECES_5000 -> R.string.architect
        Achievement.FULL_SET -> R.string.full_set
        Achievement.GAMES_10 -> R.string.regular
        Achievement.GAMES_50 -> R.string.devoted
        Achievement.GAMES_200 -> R.string.brick_addict
        Achievement.DAYS_7 -> R.string.week_of_bricks
        Achievement.DAYS_30 -> R.string.habit_forming
        Achievement.GIFTS_1 -> R.string.unwrapped
        Achievement.GIFTS_25 -> R.string.gift_hunter
        Achievement.GIFTS_100 -> R.string.santa_s_helper
        Achievement.FULLY_STOCKED -> R.string.fully_stocked
        Achievement.HAMMER -> R.string.smash
        Achievement.BOMB -> R.string.kaboom
        Achievement.SHUFFLE -> R.string.fresh_hand
        Achievement.ROTATE -> R.string.twist
        Achievement.UNDO -> R.string.second_thoughts
        Achievement.TOOLBOX -> R.string.toolbox
        Achievement.PURIST -> R.string.purist
        Achievement.LIGHT_SHOW -> R.string.light_show
    }
}
