package org.commcare.formplayer.repo;


import org.commcare.formplayer.objects.MediaMetadataRecord;
import org.commcare.formplayer.objects.SerializableFormSession;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.EntityManager;


/**
 * Tests for {@link MediaMetaDataRepo}
 */
@DataJpaTest
@AutoConfigureCache
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@EnableJpaAuditing
public class MediaMetaDataRepoTest {

    @Autowired
    public FormSessionRepo formSessionRepo;

    @Autowired
    public MediaMetaDataRepo mediaMetadataRepo;

    private String mediaId;

    private SerializableFormSession session;

    @Autowired
    private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        formSessionRepo.deleteAll();
        mediaMetadataRepo.deleteAll();
        session = formSessionRepo.saveAndFlush(new SerializableFormSession());
        mediaId = UUID.randomUUID().toString();
    }

    @Test
    public void testSaveAndLoad() {
        MediaMetadataRecord mediaMetaData = new MediaMetadataRecord(
                mediaId,
                "filePath",
                session,
                "contentType",
                4,
                "username",
                "asUser",
                "domain",
                "appid"
        );
        MediaMetadataRecord savedMediaRecord = mediaMetadataRepo.saveAndFlush(mediaMetaData);
        Assertions.assertNotNull(session);
        Assertions.assertEquals(session.getId(), savedMediaRecord.getFormSession().getId());
    }

    @Test
    public void testFormSessionCascadeAsNull() {
        MediaMetadataRecord mediaMetaData = new MediaMetadataRecord(
                mediaId,
                "filePath",
                session,
                "contentType",
                4,
                "username",
                "asUser",
                "domain",
                "appid"
        );
        MediaMetadataRecord savedMediaRecord = mediaMetadataRepo.saveAndFlush(mediaMetaData);
        // In production the media record is saved and the session deleted in separate requests.
        // Hibernate 6.6 refuses to flush a session delete while the referencing record is still
        // in the persistence context, so detach it as a separate request would.
        entityManager.clear();

        // delete form session the way FormSessionService.deleteSessionById does
        formSessionRepo.deleteById(session.getId());
        entityManager.flush();
        entityManager.clear();
        // get the meta data record to verify if the form session is set to null
        Assertions.assertNull(mediaMetadataRepo.findById(savedMediaRecord.getId()).get().getFormSession());
    }

    @Test
    public void testFindAllNullFormSession() {
        MediaMetadataRecord mediaMetaData = new MediaMetadataRecord(
                mediaId,
                "filePath",
                null,
                "contentType",
                4,
                "username",
                "asUser",
                "domain",
                "appid"
        );
        MediaMetadataRecord savedMediaRecord = mediaMetadataRepo.saveAndFlush(mediaMetaData);

        Optional<MediaMetadataRecord> fetchedMediaMetaData = mediaMetadataRepo.findById(mediaMetaData.getId());
        Assertions.assertTrue(fetchedMediaMetaData.isPresent());
        List<MediaMetadataRecord> records = mediaMetadataRepo.findByFormSessionIsNull();
        Assertions.assertEquals(1, records.size());
    }
}
