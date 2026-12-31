package com.example.svadvisor

enum class ActionType { PLAY, CHOOSE, EVOLVE, ATTACK, END_TURN }

enum class TargetZone { NONE, HAND, MY_BOARD, ENEMY_BOARD, ENEMY_LEADER }

data class CardDef(
    val id: String,
    val name: String,
    val clazz: String,
    val cost: Int,
    val attack: Int,
    val defense: Int,
    val storm: Boolean = false,
    val ward: Boolean = false,
    val rush: Boolean = false,
    val removalPower: Int = 0,
    val aoePower: Int = 0,
    val isFinisher: Boolean = false,
    val tags: List<String> = emptyList(),
    val isProvisional: Boolean = false
)

data class ArchetypeDef(
    val id: String,
    val name: String,
    val clazz: String,
    val signatureCardIds: Set<String>,
    val signatureTags: Set<String>,
    val watchCards: List<String>
)

data class HighlightTarget(
    val zone: TargetZone,
    val slotIndex: Int = 0
)

data class PlanStep(
    val stepNumber: Int,
    val action: ActionType,
    val summary: String,
    val highlight: HighlightTarget
)

data class ArchetypeGuess(
    val archetypeName: String,
    val confidence: Int,
    val seenCards: List<String>,
    val watchWarnings: List<String>,
    val basisNote: String
)

data class MatchPlan(
    val turn: Int,
    val lethal: Boolean,
    val guess: ArchetypeGuess,
    val steps: List<PlanStep>
)

data class BoardSnapshot(
    val turn: Int,
    val pp: Int,
    val enemyPp: Int,
    val myHp: Int,
    val enemyHp: Int,
    val enemyLeaderClass: String,
    val myHand: List<CardDef>,
    val myBoard: List<CardDef>,
    val enemyBoard: List<CardDef>,
    val newlySeenEnemyCards: List<CardDef>
)

data class SyncStatus(
    val state: String,
    val cardCount: Int,
    val archetypeCount: Int,
    val version: String
)

data class CatalogBundle(
    val version: String,
    val cards: Map<String, CardDef>,
    val archetypes: List<ArchetypeDef>
)
