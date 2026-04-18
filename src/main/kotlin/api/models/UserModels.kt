package dev.xyze.lychee.api.models

import dev.xyze.lychee.gd.models.GJUser
import kotlinx.serialization.Serializable

@Serializable
data class LeaderboardRow(
    val name: String,
    val id: Int,
    val stars: Int,
    val demons: Int,
    val rank: Int,
    val creatorPoints: Int,
    val icon: Int,
    val color: Int,
    val color2: Int,
    val coins: Int,
    val iconType: Int,
    val glow: Boolean,
    val accountId: Int?,
) {
    companion object {
        fun fromGJUser(user: GJUser) = LeaderboardRow(
            name = user.userName,
            id = user.userId,
            stars = user.stars,
            demons = user.demons,
            rank = user.rank,
            creatorPoints = user.creatorPoints,
            icon = user.icon,
            color = user.color,
            color2 = user.color2,
            coins = user.coins,
            iconType = user.iconType,
            glow = user.special == 2,
            accountId = user.accountId
        )
    }
}