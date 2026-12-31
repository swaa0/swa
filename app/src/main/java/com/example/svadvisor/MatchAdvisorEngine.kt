package com.example.svadvisor

class MatchAdvisorEngine(private val syncManager: AutoSyncManager) {

    private val seenEnemyCards = linkedMapOf<String, CardDef>()

    fun resetMatch() {
        seenEnemyCards.clear()
    }

    fun analyze(snapshot: BoardSnapshot): MatchPlan {
        val bundle = syncManager.currentBundle()

        // 相手の新たに見えたカードを記録（未登録なら仮登録）
        for (card in snapshot.newlySeenEnemyCards) {
            seenEnemyCards[card.id] = card
            if (!bundle.cards.containsKey(card.id)) {
                syncManager.registerProvisionalCard(card.copy(isProvisional = true))
            }
        }

        val guess = inferArchetype(snapshot.enemyLeaderClass, bundle)
        val steps = mutableListOf<PlanStep>()
        var remainingPp = snapshot.pp
        var stepNo = 1

        // 簡易リーサル判定（場の合計攻撃力 + 手札の疾走持ち）
        val boardDamage = snapshot.myBoard.sumOf { it.attack }
        val stormHand = snapshot.myHand
            .filter { it.storm && it.cost <= remainingPp }
            .sortedByDescending { it.attack }
        val stormDamage = stormHand.sumOf { it.attack }
        val enemyHasWard = snapshot.enemyBoard.any { it.ward }
        val isLethal = !enemyHasWard && (boardDamage + stormDamage) >= snapshot.enemyHp

        if (isLethal) {
            for (c in stormHand) {
                if (c.cost <= remainingPp) {
                    val idx = snapshot.myHand.indexOf(c).coerceAtLeast(0)
                    steps.add(
                        PlanStep(
                            stepNumber = stepNo++,
                            action = ActionType.PLAY,
                            summary = "${c.name}(${c.cost}) をプレイ",
                            highlight = HighlightTarget(TargetZone.HAND, idx)
                        )
                    )
                    remainingPp -= c.cost
                }
            }
            steps.add(
                PlanStep(
                    stepNumber = stepNo++,
                    action = ActionType.ATTACK,
                    summary = "全員で相手リーダーを攻撃（リーサル）",
                    highlight = HighlightTarget(TargetZone.ENEMY_LEADER, 0)
                )
            )
            return MatchPlan(
                turn = snapshot.turn,
                lethal = true,
                guess = guess,
                steps = steps
            )
        }

        // 通常進行：守護または高打点フォロワーの除去を優先
        val priorityTarget = snapshot.enemyBoard
            .withIndex()
            .sortedWith(compareByDescending<IndexedValue<CardDef>> { it.value.ward }
                .thenByDescending { it.value.attack })
            .firstOrNull()

        if (priorityTarget != null) {
            val removalCard = snapshot.myHand
                .filter { (it.removalPower > 0 || it.aoePower > 0) && it.cost <= remainingPp }
                .maxByOrNull { it.removalPower + it.aoePower }
            if (removalCard != null) {
                val idx = snapshot.myHand.indexOf(removalCard).coerceAtLeast(0)
                steps.add(
                    PlanStep(
                        stepNumber = stepNo++,
                        action = ActionType.PLAY,
                        summary = "${removalCard.name}(${removalCard.cost}) で ${priorityTarget.value.name} を処理",
                        highlight = HighlightTarget(TargetZone.HAND, idx)
                    )
                )
                remainingPp -= removalCard.cost
            } else {
                steps.add(
                    PlanStep(
                        stepNumber = stepNo++,
                        action = ActionType.ATTACK,
                        summary = "盤面のフォロワーで ${priorityTarget.value.name} を優先処理",
                        highlight = HighlightTarget(TargetZone.ENEMY_BOARD, priorityTarget.index)
                    )
                )
            }
        }

        // 余ったPPで一番重いフォロワー/カードを展開
        val playable = snapshot.myHand
            .withIndex()
            .filter { it.value.cost <= remainingPp }
            .sortedByDescending { it.value.cost }
            .firstOrNull()

        if (playable != null) {
            steps.add(
                PlanStep(
                    stepNumber = stepNo++,
                    action = ActionType.PLAY,
                    summary = "${playable.value.name}(${playable.value.cost}) を展開",
                    highlight = HighlightTarget(TargetZone.HAND, playable.index)
                )
            )
        }

        steps.add(
            PlanStep(
                stepNumber = stepNo,
                action = ActionType.END_TURN,
                summary = "ターン終了",
                highlight = HighlightTarget(TargetZone.NONE, 0)
            )
        )

        return MatchPlan(
            turn = snapshot.turn,
            lethal = false,
            guess = guess,
            steps = steps
        )
    }

    private fun inferArchetype(enemyClass: String, bundle: CatalogBundle): ArchetypeGuess {
        val candidates = bundle.archetypes.filter {
            it.clazz == enemyClass || it.clazz == "ニュートラル"
        }
        val seenIds = seenEnemyCards.keys
        val seenTags = seenEnemyCards.values.flatMap { it.tags }.toSet()

        if (candidates.isEmpty() || seenEnemyCards.isEmpty()) {
            return ArchetypeGuess(
                archetypeName = "${enemyClass}（判別中）",
                confidence = 20,
                seenCards = seenEnemyCards.values.map { it.name },
                watchWarnings = listOf("まだ相手の特徴カードが少ないため様子見"),
                basisNote = "公開情報から推定中"
            )
        }

        val scored = candidates.map { arch ->
            val idHits = seenIds.count { it in arch.signatureCardIds }
            val tagHits = seenTags.count { it in arch.signatureTags }
            val score = idHits * 35 + tagHits * 15
            arch to score
        }.sortedByDescending { it.second }

        val top = scored.first()
        val confidence = (25 + top.second).coerceIn(25, 95)

        return ArchetypeGuess(
            archetypeName = top.first.name,
            confidence = confidence,
            seenCards = seenEnemyCards.values.map { it.name },
            watchWarnings = top.first.watchCards,
            basisNote = "既出カード ${seenEnemyCards.size}枚から推定"
        )
    }
}
