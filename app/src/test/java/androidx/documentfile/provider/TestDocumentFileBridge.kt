package androidx.documentfile.provider

/**
 * Pont de test Robolectric exposant le constructeur protégé package-private de [DocumentFile]
 * sans dépendre d'API internes ni de mocks fragiles.
 */
abstract class TestDocumentFileBridge(parent: DocumentFile?) : DocumentFile(parent)
