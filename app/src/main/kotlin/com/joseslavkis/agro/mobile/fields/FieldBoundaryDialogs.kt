@file:Suppress("ktlint:standard:function-naming") // Composable functions use PascalCase by convention.

package com.joseslavkis.agro.mobile.fields

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.joseslavkis.agro.mobile.R
import com.joseslavkis.agro.mobile.core.designsystem.AgroCard
import com.joseslavkis.agro.mobile.core.designsystem.AgroSpacing
import com.joseslavkis.agro.mobile.core.designsystem.AgroTextButton
import com.joseslavkis.agro.mobile.core.domain.fields.FieldBoundary
import com.joseslavkis.agro.mobile.core.domain.fields.GeoPoint
import com.joseslavkis.agro.mobile.displayText

@Suppress("LongParameterList") // Mirrors the dialog copy, labels and two callbacks.
@Composable
internal fun BoundaryConfirmationDialog(
    title: String,
    body: String,
    confirmLabel: String,
    dismissLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.headlineSmall) },
        text = { Text(body, style = MaterialTheme.typography.bodyLarge) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.heightIn(min = AgroSpacing.minTouchTarget),
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = AgroSpacing.minTouchTarget),
            ) {
                Text(dismissLabel)
            }
        },
    )
}

@Composable
internal fun WholeFieldAdjustmentDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.whole_field_adjust_title)) },
        text = { Text(stringResource(R.string.whole_field_adjust_body)) },
        confirmButton = { AgroTextButton(stringResource(R.string.whole_field_adjust_confirm), onConfirm) },
        dismissButton = { AgroTextButton(stringResource(R.string.boundary_cancel), onDismiss) },
    )
}

@Composable
internal fun CoordinateDialog(
    title: String,
    confirmLabel: String,
    initial: GeoPoint?,
    onConfirm: (GeoPoint) -> Unit,
    onDismiss: () -> Unit,
) {
    var latitudeText by rememberSaveable {
        mutableStateOf(initial?.latitude?.let(::formatCoordinate).orEmpty())
    }
    var longitudeText by rememberSaveable {
        mutableStateOf(initial?.longitude?.let(::formatCoordinate).orEmpty())
    }
    var latitudeError by rememberSaveable { mutableStateOf(false) }
    var longitudeError by rememberSaveable { mutableStateOf(false) }
    val submit: () -> Unit = {
        val latitude = parseCoordinate(latitudeText, latitude = true)
        val longitude = parseCoordinate(longitudeText, latitude = false)
        latitudeError = latitude == null
        longitudeError = longitude == null
        if (latitude != null && longitude != null) {
            onConfirm(GeoPoint(latitude = latitude, longitude = longitude))
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(AgroSpacing.sm)) {
                Text(
                    stringResource(R.string.boundary_coordinates_help),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
                CoordinateField(
                    value = latitudeText,
                    onValueChange = {
                        latitudeText = it
                        if (latitudeError) latitudeError = false
                    },
                    label = stringResource(R.string.boundary_latitude_label),
                    error = if (latitudeError) stringResource(R.string.boundary_latitude_error) else null,
                    imeAction = ImeAction.Next,
                )
                CoordinateField(
                    value = longitudeText,
                    onValueChange = {
                        longitudeText = it
                        if (longitudeError) longitudeError = false
                    },
                    label = stringResource(R.string.boundary_longitude_label),
                    error = if (longitudeError) stringResource(R.string.boundary_longitude_error) else null,
                    imeAction = ImeAction.Done,
                )
            }
        },
        confirmButton = { AgroTextButton(confirmLabel, submit) },
        dismissButton = { AgroTextButton(stringResource(R.string.boundary_cancel), onDismiss) },
    )
}

@Composable
private fun CoordinateField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    error: String?,
    imeAction: ImeAction,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        isError = error != null,
        supportingText = error?.let { message -> { Text(message) } },
        singleLine = true,
        shape = MaterialTheme.shapes.small,
        textStyle = MaterialTheme.typography.bodyLarge,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = imeAction),
    )
}

@Composable
internal fun VerticesDialog(
    vertices: List<GeoPoint>,
    selectedVertex: Int?,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.boundary_vertices_dialog_title)) },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs),
            ) {
                itemsIndexed(vertices) { index, vertex ->
                    AgroCard(
                        onClick = {
                            onSelect(index)
                            onDismiss()
                        },
                        contentPadding = PaddingValues(AgroSpacing.sm),
                    ) {
                        Text(
                            stringResource(
                                R.string.boundary_vertex_item,
                                index + 1,
                                formatCoordinate(vertex.latitude),
                                formatCoordinate(vertex.longitude),
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (selectedVertex == index) {
                            Text(
                                stringResource(R.string.boundary_vertex_selected),
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { AgroTextButton(stringResource(R.string.boundary_close), onDismiss) },
    )
}

@Composable
internal fun ImportPreviewDialog(
    preview: BoundaryImportPreview,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.boundary_import_confirm_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(AgroSpacing.xs)) {
                Text(
                    stringResource(R.string.boundary_import_preview_file, preview.fileName, preview.format),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    stringResource(
                        R.string.boundary_import_preview_metrics,
                        preview.boundary.vertices.size,
                        preview.boundary.area.displayText(),
                        formatMeters(preview.boundary.perimeterMeters),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    stringResource(R.string.boundary_import_preview_warning),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        },
        confirmButton = { AgroTextButton(stringResource(R.string.boundary_import_use), onConfirm) },
        dismissButton = { AgroTextButton(stringResource(R.string.boundary_cancel), onDismiss) },
    )
}

@Composable
internal fun ImportErrorDialog(
    problem: BoundaryImportProblem,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.boundary_import_error_title)) },
        text = { Text(importProblemMessage(problem), style = MaterialTheme.typography.bodyLarge) },
        confirmButton = { AgroTextButton(stringResource(R.string.boundary_close), onDismiss) },
    )
}

@Composable
internal fun importProblemMessage(problem: BoundaryImportProblem): String =
    when (problem) {
        BoundaryImportProblem.EMPTY_FILE -> {
            stringResource(R.string.boundary_import_error_empty)
        }

        BoundaryImportProblem.TOO_LARGE -> {
            stringResource(R.string.boundary_import_error_too_large)
        }

        BoundaryImportProblem.UNSUPPORTED_FORMAT -> {
            stringResource(R.string.boundary_import_error_unsupported_format)
        }

        BoundaryImportProblem.INVALID_SYNTAX -> {
            stringResource(R.string.boundary_import_error_invalid_syntax)
        }

        BoundaryImportProblem.UNSUPPORTED_GEOMETRY -> {
            stringResource(R.string.boundary_import_error_unsupported_geometry)
        }

        BoundaryImportProblem.MULTIPLE_GEOMETRIES -> {
            stringResource(R.string.boundary_import_error_multiple_geometries)
        }

        BoundaryImportProblem.HOLES_NOT_SUPPORTED -> {
            stringResource(R.string.boundary_import_error_holes)
        }

        BoundaryImportProblem.NON_WGS84 -> {
            stringResource(R.string.boundary_import_error_non_wgs84)
        }

        BoundaryImportProblem.INVALID_COORDINATES -> {
            stringResource(R.string.boundary_import_error_coordinates)
        }

        BoundaryImportProblem.TOO_MANY_VERTICES -> {
            stringResource(
                R.string.boundary_import_error_too_many_vertices,
                FieldBoundary.MAX_VERTICES,
            )
        }

        BoundaryImportProblem.INVALID_POLYGON -> {
            stringResource(R.string.boundary_import_error_invalid_polygon)
        }

        BoundaryImportProblem.READ_FAILED -> {
            stringResource(R.string.boundary_import_error_read_failed)
        }
    }
