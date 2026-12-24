package com.keralaexplorer.app.ui.itinerary;

import android.text.Editable;
import android.view.View;
import android.widget.EditText;

import androidx.annotation.NonNull;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;

import com.google.android.material.textfield.TextInputLayout;

/**
 * Keeps a text field's label spoken once the field has text. TalkBack reads the
 * {@link TextInputLayout} hint only while the field is empty, so a pre-filled trip name or visit
 * length was announced as just "120, Edit box". The label is added as the field's state
 * description while it has text.
 */
final class FieldLabels {

    private FieldLabels() {
    }

    static void speakLabelWhenFilled(@NonNull TextInputLayout layout) {
        layout.setTextInputAccessibilityDelegate(new TextInputLayout.AccessibilityDelegate(layout) {
            @Override
            public void onInitializeAccessibilityNodeInfo(@NonNull View host,
                                                          @NonNull AccessibilityNodeInfoCompat info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                CharSequence hint = layout.getHint();
                EditText edit = layout.getEditText();
                Editable text = edit == null ? null : edit.getText();
                boolean filled = text != null && text.length() > 0;
                info.setStateDescription(filled && hint != null && hint.length() > 0 ? hint : null);
            }
        });
    }
}
