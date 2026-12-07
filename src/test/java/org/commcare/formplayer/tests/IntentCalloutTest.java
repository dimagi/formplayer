package org.commcare.formplayer.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.commcare.formplayer.api.json.JsonActionUtils;
import org.commcare.formplayer.beans.QuestionBean;
import org.commcare.formplayer.junit.InitializeStaticsExtension;
import org.commcare.formplayer.util.FormParseInit;
import org.commcare.formplayer.util.serializer.FormDefStringSerializer;
import org.javarosa.core.model.FormDef;
import org.javarosa.core.model.IntentCalloutExtensions;
import org.javarosa.core.model.data.StringData;
import org.javarosa.form.api.FormEntryController;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Arrays;
import java.util.Map;

/**
 * Tests parsing <code>odkx:intent</code> callouts and sending them with the question tree
 */
@ExtendWith(InitializeStaticsExtension.class)
public class IntentCalloutTest {

    private static final String FORM = "/xforms/intent_callout.xml";

    private static JSONObject findQuestion(JSONArray tree, String questionId) {
        for (int i = 0; i < tree.length(); i++) {
            JSONObject question = tree.getJSONObject(i);
            if (questionId.equals(question.optString("question_id"))) {
                return question;
            }
        }
        throw new AssertionError("No question " + questionId);
    }

    private static JSONObject intentJson(FormParseInit fpi, String questionId) {
        JSONArray tree = JsonActionUtils.getFullFormJSON(fpi.getFormEntryModel(),
                fpi.getFormEntryController());
        return findQuestion(tree, questionId);
    }

    @Test
    public void testIntentIsSentWithEvaluatedExtras() {
        JSONObject intent = intentJson(new FormParseInit(FORM), "print").getJSONObject("intent");

        assertEquals("render", intent.getString("id"));
        assertEquals("render-document", intent.getString("class"));
        assertEquals("Print", intent.getString("button_label"));
        assertEquals("Print again", intent.getString("update_button_label"));
        assertEquals("Hello Alice", intent.getJSONObject("extras").getString("greeting"));
    }

    @Test
    public void testEmptyExtrasAreLeftOut() {
        JSONObject extras = intentJson(new FormParseInit(FORM), "print")
                .getJSONObject("intent").getJSONObject("extras");

        assertFalse(extras.has("blank"));
    }

    @Test
    public void testExtrasFollowAnswers() {
        FormParseInit fpi = new FormParseInit(FORM);
        FormEntryController controller = fpi.getFormEntryController();
        controller.stepToNextEvent();
        controller.answerQuestion(new StringData("Bob"));

        JSONObject extras = intentJson(fpi, "print").getJSONObject("intent").getJSONObject("extras");

        assertEquals("Hello Bob", extras.getString("greeting"));
    }

    @Test
    public void testIntentIsKeptInQuestionBeans() throws Exception {
        FormParseInit fpi = new FormParseInit(FORM);
        JSONArray tree = JsonActionUtils.getFullFormJSON(fpi.getFormEntryModel(),
                fpi.getFormEntryController());
        QuestionBean[] beans = new ObjectMapper().readValue(tree.toString(), QuestionBean[].class);

        QuestionBean print = Arrays.stream(beans)
                .filter(bean -> "print".equals(bean.getQuestion_id()))
                .findFirst().orElseThrow();
        assertEquals("render-document", print.getIntent().get("class"));
        assertEquals("Hello Alice", ((Map<?, ?>)print.getIntent().get("extras")).get("greeting"));

        QuestionBean name = Arrays.stream(beans)
                .filter(bean -> "name".equals(bean.getQuestion_id()))
                .findFirst().orElseThrow();
        assertNull(name.getIntent());
        assertFalse(new ObjectMapper().writeValueAsString(name).contains("\"intent\""));
    }

    @Test
    public void testIntentDatatype() {
        assertEquals("intent", intentJson(new FormParseInit(FORM), "print").getString("datatype"));
    }

    @Test
    public void testQuestionWithoutIntentHasNone() {
        JSONObject question = intentJson(new FormParseInit(FORM), "name");
        assertFalse(question.has("intent"));
        assertEquals("str", question.getString("datatype"));
    }

    @Test
    public void testIntentSurvivesSerialization() throws Exception {
        FormDef formDef = new FormParseInit(FORM).getFormDef();

        FormDef copy = FormDefStringSerializer.deserialize(FormDefStringSerializer.serialize(formDef));
        JSONObject intent = intentJson(new FormParseInit(copy), "print").getJSONObject("intent");

        assertEquals("render-document", intent.getString("class"));
        assertEquals("Hello Alice", intent.getJSONObject("extras").getString("greeting"));
        assertEquals("render-document",
                copy.getExtension(IntentCalloutExtensions.class).getIntent("render").getClassName());
    }
}
