package com.joseslavkis.agro.mobile.core.domain.livestock

fun planLivestockOperation(
    command: LivestockCommand,
    context: LivestockPlanningContext,
): LivestockPlanResult {
    val planned: LivestockPlanResult =
        if (command.effectiveOn.isAfter(context.today)) {
            LivestockPlanResult.Rejected(LivestockError.FUTURE_DATE, on = command.effectiveOn)
        } else {
            when (command) {
                is LivestockCommand.InitialLoad -> initialLoad(command, context)
                is LivestockCommand.Addition -> addition(command, context)
                is LivestockCommand.Transfer -> transfer(command, context)
                is LivestockCommand.Reclassification -> reclassification(command, context)
                is LivestockCommand.Mortality -> mortality(command, context)
                is LivestockCommand.RecountCorrection -> recountCorrection(command, context)
                is LivestockCommand.OperationCorrection -> operationCorrection(command, context)
            }
        }
    return if (planned is LivestockPlanResult.Planned) {
        checkNonNegative(planned.plan, context.sectorHistory)
    } else {
        planned
    }
}

private fun initialLoad(
    command: LivestockCommand.InitialLoad,
    context: LivestockPlanningContext,
): LivestockPlanResult {
    val error =
        sectorCheck(command.sectorId, context) ?: when {
            context.sectorHistory.any { it.sectorId == command.sectorId } -> {
                rejectedPlan(LivestockError.INITIAL_LOAD_NOT_ALLOWED, command.sectorId)
            }

            command.quantities.keys != CattleCategory.ALL -> {
                rejectedPlan(LivestockError.MISSING_CATEGORIES, command.sectorId)
            }

            command.quantities.values.any { it < 0L } -> {
                rejectedPlan(LivestockError.INVALID_QUANTITIES, command.sectorId)
            }

            else -> {
                null
            }
        }
    val fieldId = context.sectors[command.sectorId]?.fieldId
    return when {
        error != null -> {
            error
        }

        fieldId == null -> {
            rejectedPlan(LivestockError.SECTOR_NOT_FOUND, command.sectorId)
        }

        else -> {
            LivestockPlanResult.Planned(
                command.toPlan(
                    LivestockMovementType.INITIAL_LOAD,
                    CattleCategory.entries.map { category ->
                        LivestockEntry(command.sectorId, fieldId, category, command.quantities.getValue(category))
                    },
                ),
            )
        }
    }
}

private fun addition(
    command: LivestockCommand.Addition,
    context: LivestockPlanningContext,
): LivestockPlanResult =
    positiveQuantities(command.quantities, command.sectorId, context)
        ?: LivestockPlanResult.Planned(
            command.toPlan(
                LivestockMovementType.ADDITION,
                signedEntries(command.quantities, command.sectorId, context, sign = 1L),
            ),
        )

private fun transfer(
    command: LivestockCommand.Transfer,
    context: LivestockPlanningContext,
): LivestockPlanResult {
    val error =
        when {
            command.fromSectorId == command.toSectorId -> {
                rejectedPlan(LivestockError.SAME_TRANSFER_SECTORS, command.fromSectorId)
            }

            else -> {
                sectorCheck(command.fromSectorId, context) ?: sectorCheck(command.toSectorId, context)
                    ?: positiveQuantities(command.quantities, command.fromSectorId, context)
            }
        }
    val origin = context.sectors[command.fromSectorId]
    val destination = context.sectors[command.toSectorId]
    return when {
        error != null -> {
            error
        }

        origin == null || destination == null -> {
            rejectedPlan(LivestockError.SECTOR_NOT_FOUND, origin?.id ?: destination?.id)
        }

        else -> {
            LivestockPlanResult.Planned(
                command.toPlan(
                    LivestockMovementType.TRANSFER,
                    buildList {
                        command.quantities.forEach { (category, head) ->
                            add(LivestockEntry(origin.id, origin.fieldId, category, -head))
                            add(LivestockEntry(destination.id, destination.fieldId, category, head))
                        }
                    },
                ),
            )
        }
    }
}

private fun reclassification(
    command: LivestockCommand.Reclassification,
    context: LivestockPlanningContext,
): LivestockPlanResult {
    val error =
        when {
            command.fromCategory == command.toCategory -> {
                rejectedPlan(LivestockError.SAME_CATEGORY, command.sectorId)
                    .copy(category = command.fromCategory)
            }

            command.head <= 0L -> {
                rejectedPlan(LivestockError.INVALID_QUANTITIES, command.sectorId)
            }

            else -> {
                sectorCheck(command.sectorId, context)
            }
        }
    val fieldId = context.sectors[command.sectorId]?.fieldId
    return when {
        error != null -> {
            error
        }

        fieldId == null -> {
            rejectedPlan(LivestockError.SECTOR_NOT_FOUND, command.sectorId)
        }

        else -> {
            LivestockPlanResult.Planned(
                command.toPlan(
                    LivestockMovementType.RECLASSIFICATION,
                    listOf(
                        LivestockEntry(command.sectorId, fieldId, command.fromCategory, -command.head),
                        LivestockEntry(command.sectorId, fieldId, command.toCategory, command.head),
                    ),
                ),
            )
        }
    }
}

private fun mortality(
    command: LivestockCommand.Mortality,
    context: LivestockPlanningContext,
): LivestockPlanResult =
    positiveQuantities(command.quantities, command.sectorId, context)
        ?: LivestockPlanResult.Planned(
            command.toPlan(
                LivestockMovementType.MORTALITY,
                signedEntries(command.quantities, command.sectorId, context, sign = -1L),
            ),
        )

private fun recountCorrection(
    command: LivestockCommand.RecountCorrection,
    context: LivestockPlanningContext,
): LivestockPlanResult {
    val entries = recountEntries(command, context)
    val error =
        sectorCheck(command.sectorId, context) ?: when {
            command.counted.isEmpty() || command.counted.values.any { it < 0L } -> {
                rejectedPlan(LivestockError.INVALID_QUANTITIES, command.sectorId)
            }

            command.correctsOperationId != null && !context.linkedOperationExists -> {
                rejectedPlan(LivestockError.CORRECTION_TARGET_NOT_FOUND, command.sectorId)
            }

            entries == null -> {
                rejectedPlan(LivestockError.INVALID_QUANTITIES, command.sectorId)
            }

            entries.isEmpty() -> {
                rejectedPlan(LivestockError.NO_CHANGES, command.sectorId)
            }

            else -> {
                null
            }
        }
    return error ?: LivestockPlanResult.Planned(
        command.toPlan(LivestockMovementType.ADJUSTMENT, entries.orEmpty(), command.correctsOperationId),
    )
}

private fun operationCorrection(
    command: LivestockCommand.OperationCorrection,
    context: LivestockPlanningContext,
): LivestockPlanResult {
    val target = context.targetEntries?.takeIf { it.isNotEmpty() }
    val sectorIds = target?.map { it.sectorId }.orEmpty().distinct()
    val entries = target?.let { inverseEntries(it, context) }
    val error =
        when {
            target == null -> {
                LivestockPlanResult.Rejected(LivestockError.CORRECTION_TARGET_NOT_FOUND)
            }

            else -> {
                sectorIds.firstNotNullOfOrNull { sectorCheck(it, context) }
                    ?: when {
                        entries == null -> rejectedPlan(LivestockError.INVALID_QUANTITIES, sectorIds.first())
                        entries.isEmpty() -> rejectedPlan(LivestockError.NO_CHANGES, sectorIds.first())
                        else -> null
                    }
            }
        }
    return error ?: LivestockPlanResult.Planned(
        command.toPlan(LivestockMovementType.ADJUSTMENT, entries.orEmpty(), command.targetOperationId),
    )
}

private fun LivestockCommand.toPlan(
    type: LivestockMovementType,
    entries: List<LivestockEntry>,
    correctsOperationId: CattleOperationId? = null,
): LivestockPlan =
    LivestockPlan(
        operationId = operationId,
        type = type,
        effectiveOn = effectiveOn,
        observation = observation?.trim()?.takeIf { it.isNotEmpty() },
        correctsOperationId = correctsOperationId,
        entries = entries.sortedWith(compareBy({ it.sectorId.value }, { it.category.id })),
    )
