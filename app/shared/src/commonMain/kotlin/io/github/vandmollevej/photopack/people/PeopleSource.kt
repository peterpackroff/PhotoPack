package io.github.vandmollevej.photopack.people

import io.github.vandmollevej.photopack.net.person
import io.github.vandmollevej.photopack.net.setPersonDates
import io.github.vandmollevej.photopack.net.PeopleGroup
import io.github.vandmollevej.photopack.net.peopleGroups
import io.github.vandmollevej.photopack.net.createPeopleGroup
import io.github.vandmollevej.photopack.net.renamePeopleGroup
import io.github.vandmollevej.photopack.net.deletePeopleGroup
import io.github.vandmollevej.photopack.net.setGroupMember
import io.github.vandmollevej.photopack.net.FacePage
import io.github.vandmollevej.photopack.net.NameResult
import io.github.vandmollevej.photopack.net.Person
import io.github.vandmollevej.photopack.net.PeoplePage
import io.github.vandmollevej.photopack.net.PeopleResult
import io.github.vandmollevej.photopack.net.PeopleStatus
import io.github.vandmollevej.photopack.net.PhotoPackApi
import io.github.vandmollevej.photopack.net.PhotoPage
import io.github.vandmollevej.photopack.net.ThumbnailResult
import io.github.vandmollevej.photopack.net.TrainingItem
import io.github.vandmollevej.photopack.net.answerFace
import io.github.vandmollevej.photopack.net.takeBackAnswer
import io.github.vandmollevej.photopack.net.checkFaces
import io.github.vandmollevej.photopack.net.faceCrop
import io.github.vandmollevej.photopack.net.ignorePerson
import io.github.vandmollevej.photopack.net.ignoreFace
import io.github.vandmollevej.photopack.net.mergeGroup
import io.github.vandmollevej.photopack.net.nameGroup
import io.github.vandmollevej.photopack.net.notAPerson
import io.github.vandmollevej.photopack.net.people
import io.github.vandmollevej.photopack.net.personFaces
import io.github.vandmollevej.photopack.net.personFilters
import io.github.vandmollevej.photopack.net.peopleStatus
import io.github.vandmollevej.photopack.net.personPhotos
import io.github.vandmollevej.photopack.net.rejectGroup
import io.github.vandmollevej.photopack.net.skipGroup
import io.github.vandmollevej.photopack.net.trainingNext
import io.github.vandmollevej.photopack.net.unassignFace

/**
 * Where the screens of People and Face training get their answers. [ApiPeopleSource] asks the PhotoPack server; the tests
 * use a made-up one. Every answer is only about what the logged-in user may see (the server sees to that).
 */
interface PeopleSource {
    suspend fun status(): PeopleResult<PeopleStatus>

    suspend fun people(cursor: String?): PeopleResult<PeoplePage>

    suspend fun personPhotos(personId: String, cursor: String?): PeopleResult<PhotoPage>

    suspend fun personFilters(personId: String): PeopleResult<PersonFilters>

    suspend fun person(personId: String): PeopleResult<Person>

    suspend fun setDates(personId: String, born: String?, died: String?): PeopleResult<Unit>

    suspend fun personFaces(personId: String, cursor: String?): PeopleResult<FacePage>

    suspend fun training(limit: Int): PeopleResult<List<TrainingItem>>

    suspend fun name(groupId: String, name: String, faces: List<String> = emptyList()): PeopleResult<NameResult>

    suspend fun merge(groupId: String, intoId: String, faces: List<String> = emptyList()): PeopleResult<Unit>

    suspend fun reject(groupId: String, notPersonId: String, faces: List<String>): PeopleResult<Unit>

    suspend fun skip(groupId: String, faces: List<String>): PeopleResult<Unit>

    suspend fun unassign(faceId: String): PeopleResult<Unit>

    suspend fun ignore(faceId: String): PeopleResult<Unit>

    suspend fun faceCrop(faceId: String): ThumbnailResult

    suspend fun ignorePerson(personId: String, faces: List<String>): PeopleResult<Unit>

    suspend fun notAPerson(personId: String, faces: List<String>): PeopleResult<Unit>

    suspend fun checkFaces(personId: String): PeopleResult<List<String>>

    suspend fun answerFace(faceId: String, personId: String, yes: Boolean): PeopleResult<Unit>
    suspend fun takeBackAnswer(faceId: String, personId: String): PeopleResult<Unit>

    suspend fun groups(): PeopleResult<List<PeopleGroup>>

    suspend fun createGroup(name: String): PeopleResult<String>

    suspend fun renameGroup(groupId: String, name: String): PeopleResult<Unit>

    suspend fun deleteGroup(groupId: String): PeopleResult<Unit>

    suspend fun setGroupMember(groupId: String, personId: String, member: Boolean): PeopleResult<Unit>
}

/** The PhotoPack server as a [PeopleSource]. */
class ApiPeopleSource(private val api: PhotoPackApi) : PeopleSource {
    override suspend fun status() = api.peopleStatus()

    // The list of People holds only the trained ones (those with a name); the rest are faces, asked about in Face training.
    override suspend fun people(cursor: String?) = api.people(cursor, named = true)

    override suspend fun personPhotos(personId: String, cursor: String?) = api.personPhotos(personId, cursor)

    override suspend fun personFilters(personId: String) = api.personFilters(personId)

    override suspend fun person(personId: String) = api.person(personId)

    override suspend fun setDates(personId: String, born: String?, died: String?) = api.setPersonDates(personId, born, died)

    override suspend fun personFaces(personId: String, cursor: String?) = api.personFaces(personId, cursor)

    override suspend fun training(limit: Int) = api.trainingNext(limit)

    override suspend fun name(groupId: String, name: String, faces: List<String>) = api.nameGroup(groupId, name, faces)

    override suspend fun merge(groupId: String, intoId: String, faces: List<String>) = api.mergeGroup(groupId, intoId, faces)

    override suspend fun reject(groupId: String, notPersonId: String, faces: List<String>) = api.rejectGroup(groupId, notPersonId, faces)

    override suspend fun skip(groupId: String, faces: List<String>) = api.skipGroup(groupId, faces)

    override suspend fun unassign(faceId: String) = api.unassignFace(faceId)

    override suspend fun ignore(faceId: String) = api.ignoreFace(faceId)

    override suspend fun faceCrop(faceId: String) = api.faceCrop(faceId)

    override suspend fun ignorePerson(personId: String, faces: List<String>) = api.ignorePerson(personId, faces)

    override suspend fun notAPerson(personId: String, faces: List<String>) = api.notAPerson(personId, faces)

    override suspend fun checkFaces(personId: String) = api.checkFaces(personId)

    override suspend fun answerFace(faceId: String, personId: String, yes: Boolean) = api.answerFace(faceId, personId, yes)
    override suspend fun takeBackAnswer(faceId: String, personId: String) = api.takeBackAnswer(faceId, personId)

    override suspend fun groups() = api.peopleGroups()

    override suspend fun createGroup(name: String) = api.createPeopleGroup(name)

    override suspend fun renameGroup(groupId: String, name: String) = api.renamePeopleGroup(groupId, name)

    override suspend fun deleteGroup(groupId: String) = api.deletePeopleGroup(groupId)

    override suspend fun setGroupMember(groupId: String, personId: String, member: Boolean) =
        api.setGroupMember(groupId, personId, member)
}
